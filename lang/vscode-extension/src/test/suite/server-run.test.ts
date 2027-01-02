import * as assert from 'node:assert';
import * as vscode from 'vscode';
import type { LanguageClient } from 'vscode-languageclient/node';
import { attachEmbeddedExecution } from '../../embedded-execution';
import { runGradle } from '../../gradle-run';

/** A client whose server answers requests with [answer], and which takes the server's notifications. */
function fakeClient(answer: (method: string, params: { runId: string }) => Promise<unknown>) {
    const handlers = new Map<string, (params: unknown) => void>();
    const client = {
        isRunning: () => true,
        sendRequest: answer,
        onNotification: (method: string, handler: (params: unknown) => void) => {
            handlers.set(method, handler);
            return new vscode.Disposable(() => handlers.delete(method));
        },
    } as unknown as LanguageClient;
    return { client, notify: (method: string, params: unknown) => handlers.get(method)?.(params) };
}

suite('Runs without a terminal', () => {
    const command = { root: '/work', args: ['-q', 'testXtc'] };

    test('a stop asks the server to stop the run, which ends once its exit arrives', async () => {
        const token = new vscode.CancellationTokenSource();
        const asked: string[] = [];
        const lines: string[] = [];
        const { client, notify } = fakeClient(async (method, { runId }) => {
            asked.push(method);
            if (method === 'xtc/runGradle') {
                notify('xtc/runOutput', { runId, text: 'running\nunfini' });
                token.cancel();
            } else {
                notify('xtc/runOutput', { runId, text: 'shed' });
                notify('xtc/runExited', { runId, exitCode: 143 });
            }
            return true;
        });
        const attached = attachEmbeddedExecution(client);
        try {
            assert.strictEqual((await runGradle(client, command, line => lines.push(line), token.token)).exitCode, 143);
            assert.deepStrictEqual(asked, ['xtc/runGradle', 'xtc/stopRun']);
            assert.deepStrictEqual(lines, ['running', 'unfinished']);
        } finally {
            attached.dispose();
        }
    });

    test('a run whose stop fails ends and says why', async () => {
        const token = new vscode.CancellationTokenSource();
        const errors: string[] = [];
        const { client } = fakeClient(async method => {
            if (method === 'xtc/stopRun') throw new Error('no connection');
            token.cancel();
        });
        const end = await runGradle(client, command, (line, error) => { if (error) errors.push(line); }, token.token);
        assert.strictEqual(end.exitCode, 1);
        assert.deepStrictEqual(errors, ['The run could not be stopped: no connection']);
    });
});
