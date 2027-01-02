import * as assert from 'node:assert';
import type { LanguageClient } from 'vscode-languageclient/node';
import { readyClient, serverStarts } from '../../server-start';

const running = { isRunning: () => true } as unknown as LanguageClient;

suite('A start of the language server', () => {
    test('is waited for by what needs the server, also where the last of several starts succeeds', async () => {
        const clients: LanguageClient[] = [];
        let finish: () => void = () => undefined;
        let fail: (reason: Error) => void = () => undefined;
        const first = serverStarts(new Promise((_, reject) => { fail = reject; }));
        const ready = readyClient(() => clients[0]);
        // a restart begins before the first start fails
        const second = serverStarts(new Promise(resolve => { finish = resolve; }));
        fail(new Error('no Java'));
        await assert.rejects(first);
        clients.push(running);
        finish();
        await second;
        assert.strictEqual(await ready, running);
    });

    test('that fails leaves no server', async () => {
        const start = serverStarts(Promise.reject(new Error('no Java')));
        assert.strictEqual(await readyClient(() => undefined), undefined);
        await assert.rejects(start);
    });
});
