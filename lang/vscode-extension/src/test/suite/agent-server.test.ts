// The Ecstasy tools for the coding agents that VS Code does not host, xtc.agents.http: a terminal has the address and the
// token of the window's language server, which answer an MCP client until the setting is off again.

import * as assert from 'node:assert';
import * as fs from 'node:fs/promises';
import * as os from 'node:os';
import * as path from 'node:path';
import * as vscode from 'vscode';
import { getClient, traceChannel } from '../../lsp-client';
import { configurationProperties } from '../../settings-report';
import { waitFor } from '../wait';

const PUBLISHER_AND_NAME = 'xtclang.xtc-language';

/** The longest the server's first start may take, against a hang only. */
const HANG_MS = 120_000;

/** What a terminal has of the tools' endpoint. */
interface Endpoint { url?: string; token?: string }

suite('Tools for agents outside VS Code', function () {
    this.timeout(HANG_MS + 30_000);
    let folder: string;

    suiteSetup(async () => {
        await vscode.extensions.getExtension(PUBLISHER_AND_NAME)?.activate();
        folder = await fs.mkdtemp(path.join(os.tmpdir(), 'xtc-agents-'));
        const fixture = vscode.Uri.joinPath(vscode.workspace.workspaceFolders![0].uri, 'hello.x');
        await vscode.window.showTextDocument(await vscode.workspace.openTextDocument(fixture));
        await waitFor(async () => getClient()?.isRunning() ?? false, Boolean, 'The language server runs', HANG_MS);
    });

    suiteTeardown(async () => {
        await turn(undefined);
        await fs.rm(folder, { recursive: true, force: true });
    });

    const turn = (on: boolean | undefined) =>
        vscode.workspace.getConfiguration('xtc.agents').update('http', on, vscode.ConfigurationTarget.Global);

    /** What a terminal that opens now has in its environment, which a program in it writes to a file. */
    async function terminal(): Promise<Endpoint> {
        const file = path.join(await fs.mkdtemp(path.join(folder, 'terminal-')), 'environment.json');
        const program = `const fs = require('fs'), { XTC_MCP_URL: url, XTC_MCP_TOKEN: token } = process.env;
            fs.writeFileSync(process.argv[1] + '.part', JSON.stringify({ url, token })); fs.renameSync(process.argv[1] + '.part', process.argv[1]);`;
        const opened = vscode.window.createTerminal({
            name: 'agent', shellPath: process.execPath, shellArgs: ['-e', program, file], env: { ELECTRON_RUN_AS_NODE: '1' },
        });
        try {
            return JSON.parse(await waitFor(async () => fs.readFile(file, 'utf8').catch(() => ''), Boolean, 'The terminal writes its environment'));
        } finally {
            opened.dispose();
        }
    }

    /** The names of the tools that [endpoint] offers, or how it refuses. */
    async function tools({ url, token }: Endpoint): Promise<string> {
        const client = { 'io.modelcontextprotocol/protocolVersion': '2026-07-28', 'io.modelcontextprotocol/clientCapabilities': {} };
        try {
            const response = await fetch(url!, {
                method: 'POST',
                headers: { 'Authorization': `Bearer ${token}`, 'MCP-Protocol-Version': '2026-07-28', 'Mcp-Method': 'tools/list' },
                body: JSON.stringify({ jsonrpc: '2.0', id: 1, method: 'tools/list', params: { _meta: client } }),
            });
            if (!response.ok) return `refused with ${response.status}`;
            const { result } = await response.json() as { result: { tools: { name: string }[] } };
            return result.tools.map(tool => tool.name).join(' ');
        } catch (error) {
            return `no answer: ${(error as Error).message}`;
        }
    }

    test('only the user settings turn it on, and it is off by default', () => {
        const packageJson = vscode.extensions.getExtension(PUBLISHER_AND_NAME)!.packageJSON;
        const setting: { default?: unknown; scope?: string } = configurationProperties(packageJson.contributes.configuration)['xtc.agents.http'];
        assert.deepStrictEqual([setting.default, setting.scope], [false, 'machine']);
    });

    test('a terminal has the address and the token of the server that runs, which no trace has, until the setting is off', async () => {
        assert.deepStrictEqual(await terminal(), {});

        await turn(true);
        const endpoint = await waitFor(terminal, ({ url }) => url !== undefined, 'A new terminal has the address');
        assert.match(endpoint.url!, /^http:\/\/127\.0\.0\.1:\d+\/mcp$/);
        assert.match(await tools(endpoint), /\bxtc_status\b/);
        assert.strictEqual(await tools({ ...endpoint, token: 'guess' }), 'refused with 401');

        const traced: string[] = [];
        const log = { info: (line: string) => { traced.push(line); }, onDidChangeLogLevel: () => undefined } as unknown as vscode.LogOutputChannel;
        traceChannel(log).trace(`Params: {"token": "${endpoint.token}"}`);
        assert.deepStrictEqual(traced, ['Params: {"token": "<token>"}']);

        // an agent may go on sending the old token to the old address, where anyone may listen now
        await vscode.commands.executeCommand('xtc.restartServer');
        const next = await waitFor(terminal, ({ url }) => url !== undefined, 'A new terminal has the restarted server');
        assert.notStrictEqual(next.token, endpoint.token);
        assert.match(await tools(next), /\bxtc_status\b/);
        assert.match(await tools({ ...next, token: endpoint.token }), /refused with 401/);

        await turn(false);
        await waitFor(() => tools(next), answer => answer.startsWith('no answer'), 'Nothing answers once the setting is off');
        assert.deepStrictEqual(await waitFor(terminal, ({ url }) => url === undefined, 'A new terminal has no address'), {});
    });
});
