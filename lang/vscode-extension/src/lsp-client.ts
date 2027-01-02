import type { ChildProcess } from 'node:child_process';
import * as vscode from 'vscode';
import {
    CloseAction,
    ConfigurationParams,
    ErrorAction,
    LanguageClient,
    LanguageClientOptions,
    MessageTransports,
    ServerOptions,
    State,
    vsdiag
} from 'vscode-languageclient/node';

import { formattingSettings, nativeFormatOnSave, readServiceSettings } from './editor-settings';
import { synchronizationOptions } from './service-settings';
import { compilerBuildModels } from './compiler-paths';
import { BuildModel } from './build-model';
import { LibraryOptions } from './library-configuration';
import { libraryOptions } from './library-settings';
import { attachDebugSessions, endAllDebugSessions } from './debug-adapter';
import { attachEmbeddedExecution, endAllRuns, forgetReplacedLibraries } from './embedded-execution';
import { endOfLineEdit } from './end-of-line';
import { attachGradleProjects, forgetGradleProjects } from './gradle-projects';
import { mayRunGradle } from './gradle-trust';
import { buildJvmArgs, findJavaExecutable } from './java';
import { compilerSourceModules, moveWithConfiguration, renameWithConfiguration } from './rename-proposal';
import { updateStatusBar } from './status-bar';
import { ServerProcess } from './server-process';
import { serverStarts } from './server-start';
import { runtimeJvmOptions, runtimeLogArguments, runtimeMemoryOptions, runtimeServerOptions, validateFolderXdk } from './runtime-settings';
import { logLevelSetting } from './log-level';
import { supportLogs } from './support-logs';
import { serviceFailure } from './service-notifications';
import { excludeGlobs } from './source-exclusions';

let client: LanguageClient | undefined;
let activeConnectionKey: string | undefined;

function connectionKey(): string {
    const settings = readServiceSettings();
    const config = vscode.workspace.getConfiguration('xtc');
    return JSON.stringify([settings.adapter, settings.textSynchronization, settings.saveFormatting, config.get('java.home', ''), config.get('sourceRoots', []), runtimeJvmOptions(), runtimeLogArguments(), runtimeServerOptions()]);
}

export function connectionSettingsChanged(): boolean { return connectionKey() !== activeConnectionKey; }

const MAX_CRASH_RESTARTS = 3;

export function getClient(): LanguageClient | undefined {
    return client;
}

/**
 * The latest diagnostics report of an open document: the version it was asked for, and its number of items; and the
 * document's last pulls, each as `version: outcome`, which tell why a report is missing when a test waits for one.
 */
export interface DiagnosticReport {
    readonly version: number;
    readonly items: number;
    readonly pulls: readonly string[];
}

/** The latest report of each open document the current connection pulled diagnostics for, by URI. */
const diagnosticReports = new Map<string, DiagnosticReport>();

/**
 * The latest diagnostics report of an open document, which says whether what VS Code shows of it is for the document's
 * current version; undefined before the first report, or when the server pushes its diagnostics instead.
 */
export function diagnosticReport(uri: vscode.Uri): DiagnosticReport | undefined {
    return diagnosticReports.get(uri.toString());
}

/** How many of the documents' diagnostic pulls are under way, which a test waits for before it takes a report as final. */
let pulling = 0;

/** The client's diagnostic pulls of documents under way, from their request to their report. */
export function pullsInFlight(): number {
    return pulling;
}

/**
 * The client's code lens work: how many of its fetches and resolves of the lenses are under way, and when it last
 * came or went, a request or the server's refresh of the lenses, which VS Code fetches only after a delay of its own.
 * A test waits on it while VS Code is still due to draw a lens.
 */
const lenses: { inFlight: number; last?: number } = { inFlight: 0 };
/** The watch of the server's refreshes of the lenses, and the client whose they are. */
let lensRefreshes: { client: LanguageClient; watch: vscode.Disposable } | undefined;

/** The client's code lens work, as [lenses] has it. */
export function lensActivity(): { readonly inFlight: number; readonly last?: number } {
    return { ...lenses };
}

/** [request], one of the client's code lens requests, counted as the client's lens work. */
async function lensed<T>(request: () => vscode.ProviderResult<T>): Promise<T | null | undefined> {
    lenses.inFlight++;
    lenses.last = Date.now();
    try {
        return await request();
    } finally {
        lenses.inFlight--;
        lenses.last = Date.now();
    }
}

/** Whether the server's diagnostics are pulled, so that each report is for a known document version. */
export function pullsDiagnostics(): boolean {
    return client?.initializeResult?.capabilities.diagnosticProvider !== undefined;
}

/**
 * The compiler's section, xtc.compiler, as the client answers the server's request for it and sends it on a change:
 * the source graph, the build models, the libraries, and the globs that discovery leaves out.
 */
export function compilerConfiguration(): { sourceModules: unknown[] | null; buildModels: BuildModel[]; libraries: LibraryOptions; exclude: string[] } {
    return { sourceModules: compilerSourceModules(), buildModels: compilerBuildModels(), libraries: libraryOptions(), exclude: excludeGlobs() };
}

export async function updateEditorConfiguration(): Promise<void> {
    if (client?.state === State.Running) {
        await client.sendNotification('workspace/didChangeConfiguration', { settings: { xtc: { presentation: {} } } });
    }
}

/** Tells a running server that xtc.server.logLevel changed, after which it asks for the level again. */
export async function updateServerLogLevel(): Promise<void> {
    if (client?.state === State.Running) {
        await client.sendNotification('workspace/didChangeConfiguration', { settings: { xtc: { server: {} } } });
    }
}

export async function updateCompilerConfiguration(): Promise<void> {
    if (client?.state === State.Running) {
        await client.sendNotification('workspace/didChangeConfiguration', { settings: { xtc: { compiler: compilerConfiguration() } } });
    }
}

/** Ends the runs and debug sessions of a server that stops, with that as their reason. */
function endRuns(): void {
    endAllRuns('The Ecstasy language server stopped, ending the run.');
    endAllDebugSessions('The Ecstasy language server stopped, ending the debug session.');
}

/** Stop the client safely, swallowing any state-related throws. */
async function safeStop(): Promise<void> {
    const c = client;
    client = undefined;
    if (!c) {
        return;
    }
    // the state listener no longer hears of this connection
    endRuns();
    try {
        await c.stop();
    } catch {
        // Client may be in starting/startFailed state — ignore.
    }
}

let starting: Promise<void> | undefined;
export function startLanguageClient(context: vscode.ExtensionContext, serverJar: string, outputChannel: vscode.LogOutputChannel): Promise<void> {
    starting ??= serverStarts(startConnection(context, serverJar, outputChannel).finally(() => { starting = undefined; }));
    return starting;
}

async function startConnection(context: vscode.ExtensionContext, serverJar: string, outputChannel: vscode.LogOutputChannel): Promise<void> {
    // These counters belong to this connection, including its automatic crash restarts.
    let crashCount = 0;
    let hasEverReachedRunning = false;
    const preferences = readServiceSettings();
    const requestedKey = connectionKey();
    let lastFormatting = formattingSettings();
    const logs = supportLogs(context);
    let launch = logs.begin('Resolving the Java runtime.\n');
    const javaExecutable = await findJavaExecutable(context).catch(error => {
        logs.finish(launch, `Startup failed: ${error}\n`);
        serviceFailure(`Cannot start Ecstasy: ${error}`);
        throw error;
    });
    const adapterArgs = preferences.adapter === 'default' ? [] : [`-Dxtc.lsp.adapter=${preferences.adapter}`];
    const jvmOptions = runtimeJvmOptions();
    const jvmArgs = [...runtimeMemoryOptions(jvmOptions), ...jvmOptions, ...runtimeLogArguments(), ...adapterArgs, ...buildJvmArgs(serverJar)];

    outputChannel.appendLine('Starting Ecstasy Language Server...');
    outputChannel.appendLine(`Java: ${javaExecutable}`);
    outputChannel.appendLine(`Args: ${jvmArgs.join(' ')}`);
    outputChannel.appendLine(`JAR: ${serverJar}`);

    // a debugger can attach to the server of an extension that is debugged itself
    const debugArgs = process.execArgv.some(arg => /^--(debug|inspect)(-brk)?(=|$)/.test(arg))
        ? ['-agentlib:jdwp=transport=dt_socket,server=y,suspend=n,quiet=y,address=5005'] : [];
    const serverProcess = new ServerProcess(javaExecutable, [...debugArgs, ...jvmArgs], context.extensionPath);
    const serverOptions: ServerOptions = () => {
        // that of this start, as its last output may come once the next has begun
        const id = launch;
        return serverProcess.start(chunk => logs.append(id, chunk.toString()));
    };

    const clientOptions: LanguageClientOptions = {
        documentSelector: [{ scheme: 'file', language: 'xtc' }, { scheme: 'ecstasy-library', language: 'xtc' }],
        outputChannel,
        traceOutputChannel: traceChannel(outputChannel),
        synchronize: {
            fileEvents: vscode.workspace.createFileSystemWatcher('**/*.x')
        },
        initializationOptions: {
            xtcDocumentSync: synchronizationOptions(preferences, false),
            xtcSourceRoots: vscode.workspace.getConfiguration('xtc').get<string[]>('sourceRoots', []),
            xtcCompiler: compilerConfiguration(),
            xtcServer: runtimeServerOptions(),
            // how a user adds the modules of other folders that use the workspace's, which the server names when a
            // rename or safe delete changes what modules outside the workspace may use
            xtcAddConsumers: 'run Ecstasy: Configure Compiler Paths and choose Add consumers from folders'
        },
        // Our startup handler reports one actionable failure; the default handler also opens
        // raw JSON-RPC and initialization popups for the same failed process.
        initializationFailedHandler: () => false,
        middleware: {
            // the version is the one the report is asked for: the client drops a report the document has moved past
            provideDiagnostics: async (document, previousResultId, token, next) => {
                // the client asks for a tab's file by its URI, also once the file is open and edited
                const opened = document instanceof vscode.Uri
                    ? vscode.workspace.textDocuments.find(each => each.uri.toString() === document.toString())
                    : document;
                const version = opened?.version;
                const key = opened?.uri.toString();
                const pulled = (outcome: string) => {
                    if (key === undefined || client !== connection) return;
                    const latest = diagnosticReports.get(key);
                    diagnosticReports.set(key, { version: latest?.version ?? -1, items: latest?.items ?? 0,
                        pulls: [...(latest?.pulls ?? []), `${version}: ${outcome}`].slice(-5) });
                };
                let report: vsdiag.DocumentDiagnosticReport | null | undefined;
                pulling++;
                try {
                    report = await next(document, previousResultId, token);
                } catch (error) {
                    pulled(`failed: ${error instanceof Error ? error.message : String(error)}`);
                    throw error;
                } finally {
                    pulling--;
                }
                if (!report) {
                    pulled('no report');
                } else if (key !== undefined && version !== undefined && client === connection) {
                    const latest = diagnosticReports.get(key);
                    const items = report.kind === vsdiag.DocumentDiagnosticReportKind.full ? report.items.length : latest?.items ?? 0;
                    const outcome = report.kind === vsdiag.DocumentDiagnosticReportKind.full ? `${items} items` : 'unchanged';
                    diagnosticReports.set(key, { version, items, pulls: [...(latest?.pulls ?? []), `${version}: ${outcome}`].slice(-5) });
                }
                return report;
            },
            // the line ending the file's .editorconfig files ask for, which no text edit can set
            provideDocumentFormattingEdits: async (document, options, token, next) => {
                const edits = await next(document, options, token);
                if (client !== connection || token.isCancellationRequested) return edits;
                const wanted = await connection.sendRequest('xtc/endOfLine', { uri: connection.code2ProtocolConverter.asUri(document.uri) }, token)
                    .catch(error => outputChannel.warn(`Could not read the line ending of ${document.uri.fsPath}: ${error}`));
                const eol = endOfLineEdit(document.eol, wanted);
                return eol ? [...(edits ?? []), eol] : edits;
            },
            provideCodeLenses: (document, token, next) => {
                // the server's refresh, after which VS Code fetches the lenses again once its delay has passed
                if (lensRefreshes?.client !== connection) {
                    lensRefreshes?.watch.dispose();
                    const watch = connection.getFeature('textDocument/codeLens').getProvider(document)?.onDidChangeCodeLensEmitter.event(() => {
                        lenses.last = Date.now();
                    });
                    lensRefreshes = watch && { client: connection, watch };
                }
                return lensed(() => next(document, token));
            },
            resolveCodeLens: (lens, token, next) => lensed(() => next(lens, token)),
            provideInlayHints: (document, range, token, next) => {
                const value = vscode.workspace.getConfiguration('xtc', document.uri).get<unknown>('inlayHints.enabled', true);
                const enabled = typeof value === 'boolean' ? value : preferences.inlayHints;
                return enabled ? next(document, range, token) : [];
            },
            // Save ownership is checked per document at the instant of saving, including
            // language/folder overrides changed after initialization.
            willSaveWaitUntil: (event, next) => nativeFormatOnSave(event.document) ? Promise.resolve([]) : next(event),
            provideRenameEdits: (document, position, name, token, next) => {
                if (client !== connection) return null;
                return connection.initializeResult?.capabilities.experimental?.xtcRenameProposal === 1
                    ? renameWithConfiguration(connection, document, position, name, token)
                    : next(document, position, name, token);
            },
            workspace: {
                willRenameFiles: (event, next) => {
                    if (client !== connection) return Promise.resolve(null);
                    return connection.initializeResult?.capabilities.experimental?.xtcFileMoveProposal === 1
                        ? moveWithConfiguration(connection, event) : next(event);
                },
                configuration: (params: ConfigurationParams) => {
                    return params.items.map(item => {
                        if (item.section === 'xtc.compiler') {
                            return compilerConfiguration();
                        }
                        if (item.section === 'xtc.server.logLevel') {
                            return logLevelSetting();
                        }
                        if (item.section === 'xtc.codeLens') {
                            const resource = item.scopeUri ? vscode.Uri.parse(item.scopeUri) : undefined;
                            return { references: vscode.workspace.getConfiguration('xtc.codeLens', resource).get('references', true) };
                        }
                        if (item.section === 'xtc.formatting') {
                            try { lastFormatting = formattingSettings(); }
                            catch (error) { outputChannel.warn(`Retaining previous Ecstasy formatting settings: ${error}`); }
                            return lastFormatting;
                        }
                        return {};
                    });
                }
            }
        },
        errorHandler: {
            error: (_error, _message, count) => {
                if (count && count <= 3) {
                    return { action: ErrorAction.Continue };
                }
                return { action: ErrorAction.Shutdown };
            },
            closed: () => {
                if (client !== connection) return { action: CloseAction.DoNotRestart, handled: true };
                if (!hasEverReachedRunning) {
                    // Server died before reaching Running state (startup crash), such as with an
                    // unsupported Java: a restart would only crash again.
                    updateStatusBar('error');
                    return { action: CloseAction.DoNotRestart, handled: true };
                }
                crashCount++;
                if (crashCount <= MAX_CRASH_RESTARTS) {
                    updateStatusBar('starting');
                    return { action: CloseAction.Restart };
                }
                updateStatusBar('stopped');
                serviceFailure(`Ecstasy Language Server crashed ${crashCount} times and will not restart automatically.`);
                return { action: CloseAction.DoNotRestart, handled: true };
            }
        }
    };

    // the client's ID names the settings it reads: xtc.trace.server, which says how much it traces
    const connection = new class extends LanguageClient {
        override async start(): Promise<void> {
            try {
                await super.start();
                if (!this.isRunning()) throw new Error('Server stopped before initialization completed');
            } catch (error) {
                if (client === this) {
                    const message = error instanceof Error ? error.message : String(error);
                    logs.finish(launch, `Startup failed: ${message}\n`);
                    serviceFailure('Ecstasy Language Server could not start. Check the Java runtime and JVM options; details are in the server log.');
                    updateStatusBar('error');
                }
                throw error;
            }
        }

        /** The process that the extension started, which the client does not know as its own. */
        override get serverProcess(): ChildProcess | undefined {
            return serverProcess.current;
        }

        override async stop(timeout?: number): Promise<void> {
            // the client may have started the next one by the time that this fails
            const stopping = serverProcess.current;
            try {
                await super.stop(timeout);
            } catch (error) {
                // such as of one that still starts, which was not asked to end
                serverProcess.end(0, stopping);
                throw error;
            }
        }

        override error(message: string, data?: unknown, showNotification?: boolean | 'force'): void {
            // Keep full transport detail in Output. Startup/disconnect notifications have an owner.
            super.error(message, data, this.isRunning() ? showNotification : false);
        }

        protected override async createMessageTransports(encoding: string): Promise<MessageTransports> {
            const id = logs.begin(`Java: ${javaExecutable}\nArguments: ${jvmArgs.join(' ')}\n`);
            launch = id;
            const transports = await super.createMessageTransports(encoding);
            serverProcess.current?.once('exit', (code, signal) => logs.finish(id, `\nProcess exited: code=${code}, signal=${signal ?? 'none'}\n`));
            return transports;
        }
    }(
        'xtc',
        'Ecstasy Language Server',
        serverOptions,
        clientOptions
    );

    client = connection;
    // a report of the previous connection's server says nothing of what this one shows
    diagnosticReports.clear();
    attachEmbeddedExecution(connection);
    attachGradleProjects(connection);
    attachDebugSessions(connection);
    // Gradle runs the workspace's build scripts
    connection.onRequest('xtc/mayRunGradle', ({ root }: { root: string }, token: vscode.CancellationToken) => mayRunGradle(root, context.workspaceState, token));

    activeConnectionKey = requestedKey;
    const startingClient = client;
    client.onDidChangeState(({ newState }) => {
        // also of a connection that is no longer the current one
        if (newState !== State.Starting && newState !== State.Running) serverProcess.end();
        if (client !== connection) return;
        const stateMap = {
            [State.Starting]: 'starting' as const,
            [State.Running]: 'ready' as const,
            [State.Stopped]: 'stopped' as const
        };
        
        if (newState === State.Running) {
            crashCount = 0;
            hasEverReachedRunning = true;
            const id = launch;
            void connection.sendRequest<{ adapter: string; logs: { directory: string; traceDirectory: string } }>('xtc/languageServiceStatus')
                .then(status => {
                    if (client === connection && connection.isRunning()) {
                        logs.remember(id, status);
                        updateStatusBar('ready', status.adapter);
                    }
                })
                .catch(error => outputChannel.warn(`Could not record Ecstasy log session: ${error}`));
        }
        
        if (newState === State.Stopped) {
            endRuns();
            forgetReplacedLibraries();
            forgetGradleProjects();
        }

        const status = stateMap[newState as keyof typeof stateMap];
        if (status) {
            updateStatusBar(status);
        }
    });

    updateStatusBar('starting');

    await startingClient.start().catch(err => {
        serverProcess.end();
        if (client !== connection) throw err;
        const message = err?.message ?? String(err);
        console.warn('Ecstasy Language Server failed to start:', message);

        updateStatusBar('error');
        if (client === startingClient) client = undefined;
        throw err;
    });
}

// Restart requests share one operation; settings changes during startup are applied in order.
let restarting: Promise<void> | undefined;
let restartRevision = 0;
export function restartLanguageClient(context: vscode.ExtensionContext, serverJar: string, outputChannel: vscode.LogOutputChannel): Promise<void> {
    readServiceSettings();
    runtimeJvmOptions(); // Validate before stopping a working connection.
    runtimeLogArguments();
    validateFolderXdk();
    formattingSettings(); // Reject malformed settings before stopping a valid connection.
    restartRevision++;
    restarting ??= serverStarts((async () => {
        let applied: number;
        do {
            applied = restartRevision;
            await starting?.catch(() => {});
            await safeStop();
            await startLanguageClient(context, serverJar, outputChannel);
        } while (applied !== restartRevision);
    })().finally(() => { restarting = undefined; }));
    return restarting;
}

export async function stopLanguageClient(): Promise<void> {
    await restarting?.catch(() => {});
    await starting?.catch(() => {});
    await safeStop();
}

/** The trace channels, one for each log they write to. */
const traceChannels = new WeakMap<vscode.LogOutputChannel, vscode.LogOutputChannel>();

/**
 * The language client's trace channel, which writes to [log]: vscode-languageclient traces the messages only while
 * its trace channel is at the Trace level, and then as that level's lines, which a log at its default Info level
 * leaves out. So xtc.trace.server, the setting for it, traced nothing unless the log's level was set to Trace as well.
 * This channel is at the Trace level while xtc.trace.server traces, and writes its traces as lines at [log]'s level;
 * the setting's messages or verbose says how much the client traces, as its ID names the setting.
 */
export function traceChannel(log: vscode.LogOutputChannel): vscode.LogOutputChannel {
    const known = traceChannels.get(log);
    if (known) return known;
    const tracing = () => vscode.workspace.getConfiguration('xtc').get<string>('trace.server', 'off') !== 'off';
    const level = () => tracing() ? vscode.LogLevel.Trace : log.logLevel;
    const changed = new vscode.EventEmitter<vscode.LogLevel>();
    log.onDidChangeLogLevel(() => changed.fire(level()));
    vscode.workspace.onDidChangeConfiguration(event => {
        if (event.affectsConfiguration('xtc.trace.server')) changed.fire(level());
    });
    const channel: vscode.LogOutputChannel = {
        name: log.name,
        get logLevel() { return level(); },
        onDidChangeLogLevel: changed.event,
        trace: (message, ...args) => log.info(message, ...args),
        debug: (message, ...args) => log.debug(message, ...args),
        info: (message, ...args) => log.info(message, ...args),
        warn: (message, ...args) => log.warn(message, ...args),
        error: (error, ...args) => log.error(error, ...args),
        append: value => log.append(value),
        appendLine: value => log.appendLine(value),
        replace: value => log.replace(value),
        clear: () => log.clear(),
        show: (column?: vscode.ViewColumn | boolean, preserveFocus?: boolean) =>
            typeof column === 'boolean' ? log.show(column) : log.show(column, preserveFocus),
        hide: () => log.hide(),
        dispose: () => changed.dispose(),
    };
    traceChannels.set(log, channel);
    return channel;
}
