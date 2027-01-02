import { configureCompilerLibraries, editOrderedPaths, libraryOptions } from './library-settings';
import * as path from 'node:path';
import * as vscode from 'vscode';
import { BuildModel, describeBuildModel, mergeBuildModels, modelPath, readBuildModel, readCompilerReport, workspaceModelPath } from './build-model';
import { requestFailure } from './embedded-execution';
import { getClient, updateCompilerConfiguration } from './lsp-client';
import { compilerSourceModules } from './rename-proposal';
import { SourceModule } from './source-graph-configuration';

/** Each folder's last Gradle model that could be read, by the folder's URI. */
const accepted = new Map<string, BuildModel>();
/** What came of each folder's last import, by the folder's URI. */
const outcomes = new Map<string, string>();

/** The workspace's Gradle model; a folder whose file cannot be read keeps the model it had. */
export function compilerBuildModels(): BuildModel[] {
    const folders = (vscode.workspace.workspaceFolders ?? []).filter(folder => folder.uri.scheme === 'file');
    const open = new Set(folders.map(folder => folder.uri.toString()));
    [...accepted.keys()].filter(key => !open.has(key)).forEach(key => accepted.delete(key));
    for (const folder of folders) {
        try {
            const model = readBuildModel(folder.uri.fsPath);
            if (model) accepted.set(folder.uri.toString(), model); else accepted.delete(folder.uri.toString());
        } catch (error) { console.warn(`Invalid Ecstasy Gradle model; retaining previous import: ${error}`); }
    }
    return accepted.size === 0 ? [] : [mergeBuildModels([...accepted.values()])];
}

async function folder(): Promise<vscode.WorkspaceFolder | undefined> {
    const folders = vscode.workspace.workspaceFolders ?? [];
    return folders.length === 1 ? folders[0] : vscode.window.showWorkspaceFolderPick();
}

/**
 * Has the language server import the folder's Gradle build, which writes the model that the folder then has. Its
 * notification cancels it, and so does the folder's removal. A failed or canceled import leaves the last model.
 */
export async function refreshCompilerBuild(prepare = false, selected?: vscode.WorkspaceFolder): Promise<void> {
    const owner = selected ?? await folder();
    if (!owner) return;
    const client = getClient();
    if (!client) throw new Error('The Ecstasy language server, which imports the Gradle build, is not running.');
    const key = owner.uri.toString();
    const cancellation = new vscode.CancellationTokenSource();
    const removed = vscode.workspace.onDidChangeWorkspaceFolders(event => {
        if (event.removed.some(each => each.uri.toString() === key)) cancellation.cancel();
    });
    const ended = (outcome: string) => outcomes.set(key, `${outcome}\nLast import: ${new Date().toISOString()}`);
    try {
        await vscode.window.withProgress({
            location: vscode.ProgressLocation.Notification,
            title: `Ecstasy — ${prepare ? 'preparing generated inputs' : 'refreshing compiler paths'} (${owner.name})`,
            cancellable: true,
        }, async (_, token) => {
            const canceled = token.onCancellationRequested(() => cancellation.cancel());
            try {
                const model = await client.sendRequest<string | null>('xtc/importGradle', { root: key, prepare }, cancellation.token)
                    .catch((error: unknown) => Promise.reject(new Error(requestFailure(error, cancellation.token.isCancellationRequested))));
                if (model === null) throw new Error(`No build of ${owner.name} uses the Ecstasy plugin`);
            } finally { canceled.dispose(); }
        });
        ended('Ecstasy compiler inputs imported.');
        await updateCompilerConfiguration();
    } catch (error) {
        if (cancellation.token.isCancellationRequested) {
            ended('Import canceled; previous compiler configuration retained.');
            return;
        }
        ended(`Import failed; previous compiler configuration retained. ${error instanceof Error ? error.message : error}`);
        throw error;
    } finally {
        removed.dispose();
        cancellation.dispose();
    }
}

/** A dialog owns a settings snapshot only until another edit, import or connection replaces it. */
export class CompilerPathDraft implements vscode.Disposable {
    private readonly invalid = new AbortController();
    private readonly connection = getClient();
    private readonly snapshot = this.inputs();
    private readonly subscriptions: vscode.Disposable[];

    constructor(changed: vscode.Event<void>) {
        const invalidate = () => this.invalid.abort();
        this.subscriptions = [changed(invalidate),
            vscode.workspace.onDidChangeWorkspaceFolders(invalidate),
            vscode.workspace.onDidChangeConfiguration(event => {
                if (event.affectsConfiguration('xtc.compiler')) invalidate();
            })];
    }

    private inputs(): string {
        return JSON.stringify([compilerSourceModules(),
            vscode.workspace.workspaceFolders?.map(folder => folder.uri.toString()),
            vscode.workspace.workspaceFile?.toString()]);
    }

    assertCurrent(): void {
        if (this.invalid.signal.aborted || this.connection !== getClient() || this.snapshot !== this.inputs()) {
            throw new Error('Compiler paths changed while this dialog was open. Reopen Configure Compiler Paths to edit the current configuration.');
        }
    }

    dispose(): void {
        this.invalid.abort();
        this.subscriptions.forEach(subscription => subscription.dispose());
    }
}

/**
 * Searches folders outside the graph for modules that import it, directly or through each other, and adds the
 * chosen ones to the explicit source modules. The server installs nothing; this setting stays the manifest.
 */
async function addConsumers(draft: CompilerPathDraft): Promise<void> {
    const roots = await vscode.window.showOpenDialog({ canSelectFiles: false, canSelectFolders: true, canSelectMany: true, openLabel: 'Search for consumers' });
    if (!roots?.length) return;
    const found = await getClient()?.sendRequest<{ modules: SourceModule[]; conflicts: SourceModule[] }>('xtc/discoverConsumers', { roots: roots.map(root => root.toString()) });
    if (!found) return;
    if (found.conflicts.length) {
        void vscode.window.showWarningMessage(`Skipped modules whose names are already taken: ${found.conflicts.map(module => `${module.name} (${vscode.Uri.parse(module.uri).fsPath})`).join(', ')}`);
    }
    if (!found.modules.length) {
        void vscode.window.showInformationMessage('No module in the chosen folders imports the current source graph.');
        return;
    }
    const picks = await vscode.window.showQuickPick(
        found.modules.map(module => ({ label: module.name, description: vscode.Uri.parse(module.uri).fsPath, picked: true, module })),
        { canPickMany: true, title: 'Add consumers to the explicit source modules' });
    if (!picks?.length) return;
    const effective = (compilerSourceModules() as SourceModule[] | null) ?? await getClient()?.sendRequest<SourceModule[]>('xtc/compilerSourceModules') ?? [];
    draft.assertCurrent();
    await vscode.workspace.getConfiguration('xtc.compiler').update('sourceModules', [...effective, ...picks.map(pick => pick.module)], vscode.ConfigurationTarget.Workspace);
}

export function registerCompilerPaths(context: vscode.ExtensionContext): void {
    const output = vscode.window.createOutputChannel('Ecstasy Compiler Paths');
    const draftsChanged = new vscode.EventEmitter<void>();
    const report = async () => {
        output.clear();
        output.appendLine(compilerSourceModules() === null ? 'Effective source origin: Gradle model where imported; workspace conventions otherwise.' : 'Effective source origin: explicit workspace override (preserved across Gradle refresh).');
        output.appendLine('Bundled XDK: read-only, always included.');
        const libraries = libraryOptions();
        output.appendLine(libraries.modulePath === null ? 'External binary paths: inherited from Gradle.' : 'External binary paths: explicit workspace/application override (ordered).');
        output.appendLine(JSON.stringify(libraries, null, 2));
        const modules = await getClient()?.sendRequest<SourceModule[]>('xtc/compilerSourceModules');
        output.appendLine(JSON.stringify(modules ?? [], null, 2));
        compilerBuildModels().forEach(model => output.appendLine(describeBuildModel(model)));
        (vscode.workspace.workspaceFolders ?? []).forEach(folder => {
            output.appendLine(`${folder.name}: ${outcomes.get(folder.uri.toString()) ?? 'No compiler import run in this editor session.'}`);
        });
        output.show(true);
    };
    const configure = async () => {
        draftsChanged.fire();
        const draft = new CompilerPathDraft(draftsChanged.event);
        try {
            const selection = await vscode.window.showQuickPick(['Show effective paths', 'Refresh Gradle model', 'Prepare generated resources', 'Open build file', 'Edit explicit module paths', 'Add consumers from folders', 'Reset to build model / discovery']);
            if (selection === 'Show effective paths') return report();
            if (selection === 'Refresh Gradle model') return refreshCompilerBuild();
            if (selection === 'Prepare generated resources') return refreshCompilerBuild(true);
            if (selection === 'Reset to build model / discovery') {
                draft.assertCurrent();
                await vscode.workspace.getConfiguration('xtc.compiler').update('sourceModules', null, vscode.ConfigurationTarget.Workspace);
                return;
            }
            if (selection === 'Open build file') {
                const entries = compilerBuildModels().flatMap(model => model.sourceSets);
                const selected = await vscode.window.showQuickPick([...new Set(entries.map(entry => entry.buildFile))]);
                if (selected) await vscode.window.showTextDocument(vscode.Uri.parse(selected));
                return;
            }
            if (selection === 'Add consumers from folders') return addConsumers(draft);
            if (selection !== 'Edit explicit module paths') return;
            const owner = await folder();
            if (!owner) return;
            const effective = (compilerSourceModules() as SourceModule[] | null) ?? await getClient()?.sendRequest<SourceModule[]>('xtc/compilerSourceModules') ?? [];
            const chosen = await vscode.window.showQuickPick([...effective.map(module => module.name), 'Add module']);
            if (!chosen) return;
            const previous = effective.find(module => module.name === chosen);
            const name = previous?.name ?? await vscode.window.showInputBox({ prompt: 'Module name' });
            if (!name) return;
            const mode = await vscode.window.showQuickPick(['Choose module file', 'Enter module path']);
            if (!mode) return;
            const uri = mode === 'Choose module file'
                ? (await vscode.window.showOpenDialog({ canSelectFiles: true, canSelectFolders: false, canSelectMany: false, filters: { Ecstasy: ['x'] }, defaultUri: owner.uri }))?.[0]?.toString()
                : await vscode.window.showInputBox({ prompt: 'Module root file URI or path relative to the selected workspace folder', value: previous?.uri });
            if (!uri) return;
            const resourceMode = await vscode.window.showQuickPick(['Automatic resource directories', 'Edit ordered resource directories']);
            if (!resourceMode) return;
            const resources = resourceMode === 'Automatic resource directories' ? null :
                await editOrderedPaths(previous?.resourceRoots ?? [], 'Ecstasy Resource Directories', true);
            if (resources === undefined) return;
            const dependencies = await vscode.window.showInputBox({ prompt: 'Source dependencies, separated by commas', value: previous?.dependencies?.join(', ') ?? '' });
            if (dependencies === undefined) return;
            const resolve = (value: string) => value.startsWith('file:') ? vscode.Uri.parse(value).toString() : vscode.Uri.file(path.resolve(owner.uri.fsPath, value)).toString();
            const roots = resources;
            if (roots !== null && (!Array.isArray(roots) || roots.some(value => typeof value !== 'string'))) throw new Error('Resource roots must be a JSON array of paths.');
            const replacement: SourceModule = { name, uri: resolve(uri), dependencies: dependencies.split(',').map(value => value.trim()).filter(Boolean), resourceRoots: roots === null ? null : roots.map(resolve) };
            draft.assertCurrent();
            await vscode.workspace.getConfiguration('xtc.compiler').update('sourceModules', [...effective.filter(module => module.name !== name), replacement], vscode.ConfigurationTarget.Workspace);
        } finally {
            draft.dispose();
        }
    };
    const guarded = (action: () => Promise<void>) => async () => {
        try { await action(); } catch (error) { void vscode.window.showErrorMessage(String(error)); }
    };
    const watchers = new Map<string, vscode.Disposable>();
    const changed = () => { draftsChanged.fire(); void updateCompilerConfiguration().catch(error => output.appendLine(String(error))); };
    const watch = (owner: vscode.WorkspaceFolder) => {
        const watcher = vscode.workspace.createFileSystemWatcher(new vscode.RelativePattern(owner, '{' + modelPath + ',' + workspaceModelPath + '}'));
        watchers.set(owner.uri.toString(), vscode.Disposable.from(watcher, watcher.onDidCreate(changed), watcher.onDidChange(changed), watcher.onDidDelete(changed)));
    };
    (vscode.workspace.workspaceFolders ?? []).forEach(watch);
    context.subscriptions.push(output, { dispose: () => {
        draftsChanged.fire();
        draftsChanged.dispose();
        watchers.forEach(watcher => watcher.dispose());
    } },
        vscode.tasks.onDidEndTaskProcess(event => {
            const task = event.execution.task;
            const owner = task.scope;
            // Observe the public task lifecycle rather than depending on a particular Java or
            // Gradle extension. An import is no task, so it does not trigger another one.
            if (event.exitCode !== 0 || task.definition.type !== 'gradle' || !owner || typeof owner === 'number' ||
                !vscode.workspace.isTrusted || owner.uri.scheme !== 'file' ||
                readCompilerReport(owner.uri.fsPath) === undefined) return;
            void refreshCompilerBuild(false, owner).catch(error => output.appendLine(`Automatic compiler refresh failed: ${error}`));
        }),
        vscode.workspace.onDidChangeWorkspaceFolders(event => {
            event.removed.forEach(owner => {
                const key = owner.uri.toString();
                outcomes.delete(key);
                watchers.get(key)?.dispose(); watchers.delete(key);
            });
            event.added.forEach(watch);
            changed();
        }),
        vscode.commands.registerCommand('xtc.configureCompilerLibraries', guarded(configureCompilerLibraries)),
        vscode.commands.registerCommand('xtc.configureCompilerPaths', guarded(configure)),
        vscode.commands.registerCommand('xtc.showCompilerPaths', guarded(report)),
        vscode.commands.registerCommand('xtc.refreshCompilerBuild', guarded(() => refreshCompilerBuild())),
        vscode.commands.registerCommand('xtc.prepareCompilerInputs', guarded(() => refreshCompilerBuild(true))));
}
