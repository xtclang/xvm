import * as assert from 'node:assert';
import { execFile } from 'node:child_process';
import * as path from 'node:path';
import { promisify } from 'node:util';
import * as vscode from 'vscode';
import { LSPErrorCodes, ProgressType, WorkDoneProgressBegin, WorkDoneProgressEnd, WorkDoneProgressReport } from 'vscode-languageclient/node';
import { getClient } from '../../lsp-client';
import { happenedCount } from '../uiWait';
import { caseSignal } from '../wait';
import { WorkbenchUi } from '../workbenchUi';
import { client, eventually, hover, noErrors, playbook } from './support';

export function progressCases(): void {
    playbook('X145', async (workspace, data) => {
        await workspace.write(data.file, data.source);
        await workspace.configure([{ name: data.module, uri: workspace.uri(data.file).toString() }]);
        const document = await workspace.open(data.file);
        const cancelUi = process.env.XTC_PLAYBOOK_CANCEL_UI === 'true';
        const ui = cancelUi ? await WorkbenchUi.connect() : undefined;
        const workload = (methods: number) => `module ${data.module} {\n    static Int value = 1;\n${Array.from({ length: methods }, (_, i) =>
            `    Int read${i}() { return value; }`).join('\n')}\n}\n`;
        const large = workload(data.methods);
        // the reference searches in this file wait until they are canceled, so that the case acts on work that has not
        // finished however fast the machine is: the server it restarts holds them
        process.env.XTC_LSP_TEST_HOLD_REFERENCES = path.basename(data.file);
        const unheld = getClient();
        try {
            await vscode.commands.executeCommand('xtc.restartServer');
            await eventually(async () => getClient() !== unheld && !!getClient()?.initializeResult, ready => ready,
                'The server that holds the searches starts');
        } catch (error) {
            delete process.env.XTC_LSP_TEST_HOLD_REFERENCES;
            throw error;
        }
        const connection = client();
        const titles = new Map<string | number, string>();
        const messages: string[] = [];
        const original = connection.onProgress;
        const subscribe = original.bind(connection);
        // Observe registration without replacing the SDK handler or inventing progress events.
        connection.onProgress = <P>(type: ProgressType<P>, token: string | number, handler: (value: P) => void) => subscribe(type, token, (value: P) => {
            // The extension is bundled, so its ProgressType singleton has a different identity
            // from the test runner's module. Observe the wire value, not that module singleton.
            if (typeof value === 'object' && value !== null && 'kind' in value) {
                const event = value as WorkDoneProgressBegin | WorkDoneProgressReport | WorkDoneProgressEnd;
                if (event.kind === 'begin') { titles.set(token, event.title); }
                if (titles.get(token) === 'Finding references' && event.message) { messages.push(event.message); }
                if (event.kind === 'end') { titles.delete(token); }
            }
            handler(value);
        });
        const features = Reflect.get(connection, '_features') as object[];
        const feature = features.find(item => Reflect.get(item, 'activeParts') instanceof Set);
        assert.ok(feature, 'Installed SDK progress feature');
        // Test-only SDK observation: _progress and _cancellationToken are populated by the real
        // workbench withProgress callback. Fail on SDK shape changes rather than mocking the UI.
        const parts = Reflect.get(feature, 'activeParts') as Set<object>;
        assert.ok(parts instanceof Set);
        function active(): vscode.CancellationToken[] {
            return [...parts].filter(part => titles.get(Reflect.get(part, '_token')) === 'Finding references'
                && Reflect.get(part, '_progress')).map(part => Reflect.get(part, '_cancellationToken'));
        }
        async function start(text: string) {
            await workspace.replace(document, text, false);
            let completed = false;
            // ContentModified answers in a row with nothing that happened between them, and how much had happened at the last.
            let modified = 0;
            let seen = happenedCount();
            async function references(): Promise<unknown> {
                assert.strictEqual(document.getText(), text, 'Progress workload was not externally edited');
                try {
                    return await client().sendRequest('textDocument/references', {
                        textDocument: { uri: document.uri.toString() }, position: document.positionAt(text.indexOf('value')),
                        context: { includeDeclaration: true }
                    });
                } catch (error) {
                    // A delayed fixture-create watch can retire this read. Re-request only, while something changed
                    // between the answers; three with nothing between are final. Never replay the edit, cancel,
                    // restart or an already completed mutation.
                    if ((error as { code?: number }).code === LSPErrorCodes.ContentModified) {
                        modified = happenedCount() === seen ? modified + 1 : 1;
                        seen = happenedCount();
                        if (modified < 3) { return references(); }
                    }
                    throw error;
                }
            }
            const outcome = references().then(() => ({ error: undefined }), (error: unknown) => ({ error }))
                .finally(() => { completed = true; });
            const tokens = await eventually(async () => {
                assert.ok(!completed, 'Workload must remain pending until native progress is exercised');
                return active();
            }, values => values.length === 1, 'Real compiler reference progress');
            return { outcome, token: tokens[0], completed: () => completed };
        }
        try {
            await vscode.commands.executeCommand('notifications.clearAll');
            const canceled = await start(cancelUi ? workload(data.uiMethods) : large);
            assert.ok(messages.some(message => message.includes(data.file.split('/').pop()!)),
                'Reference progress identifies the source being analyzed');
            if (cancelUi) {
                // Only the visible Cancel button may cancel this query. A completed workload
                // remains a failure; the UI driver has no direct cancellation fallback.
                await vscode.commands.executeCommand('notifications.showList');
                await ui!.cancelReferences();
            } else {
                // Ordinary unattended runs exercise the real workbench token callback.
                const cancel = Reflect.get(canceled.token, 'cancel') as () => void;
                assert.strictEqual(typeof cancel, 'function');
                cancel.call(canceled.token);
            }
            await eventually(async () => {
                assert.ok(!canceled.completed() || canceled.token.isCancellationRequested,
                    'Workload completed before Cancel was exercised');
                return canceled.token.isCancellationRequested;
            }, value => value, 'Native progress Cancel action');
            const result = await canceled.outcome;
            assert.strictEqual((result.error as { code?: number })?.code, LSPErrorCodes.RequestCancelled, 'Pending reference request is canceled');
            await eventually(async () => active().length, size => size === 0, 'Canceled progress disappears');
            assert.ok((await hover(document, document.positionAt(large.indexOf('value')))).includes('Int'));
            await noErrors(document.uri);
            const before = await client().sendRequest<{ pid: number }>('xtc/languageServiceStatus', {});
            const pending = await start(large + '// unsaved restart\n');
            // the server that the restart starts holds no search, as the rest of the run's do not
            delete process.env.XTC_LSP_TEST_HOLD_REFERENCES;
            const script = path.resolve(__dirname, '../../../../scripts/xtc-lsp');
            // As long as the case goes on, which the server's restart keeps under way; a case given up on ends it.
            // The script waits for the restart's answer at most its longest, 600 s, as a last resort.
            await promisify(execFile)('python3', [script, 'restart', '--project', vscode.workspace.workspaceFolders![0].uri.fsPath,
                '--ide', 'vscode', '--timeout', '600'], { signal: caseSignal() });
            assert.ok((await pending.outcome).error, 'Restart retires the pending reader');
            await eventually(async () => { try { process.kill(before.pid, 0); return false; } catch { return true; } },
                value => value, 'Old server process exits');
            const after = await client().sendRequest<{ pid: number }>('xtc/languageServiceStatus', {});
            assert.notStrictEqual(after.pid, before.pid);
            assert.strictEqual(document.getText(), large + '// unsaved restart\n');
            await workspace.replace(document, data.source);
            await noErrors(document.uri);
            await eventually(async () => active().length, size => size === 0, 'Disconnected progress disappears');
        } finally {
            delete process.env.XTC_LSP_TEST_HOLD_REFERENCES;
            connection.onProgress = original;
            if (cancelUi) { await vscode.commands.executeCommand('notifications.hideList'); }
            await ui?.close();
        }
    });
}
