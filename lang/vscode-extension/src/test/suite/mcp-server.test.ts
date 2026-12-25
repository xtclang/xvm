// The MCP server that the extension offers VS Code's coding agents: one definition over the workspace's folders, whose
// command line starts a server that lists the tools and serves those folders. The test profile has VS Code's AI features
// off, so VS Code starts no MCP server here; the test resolves the definition and starts it, as VS Code does.

import * as assert from 'node:assert';
import { spawn } from 'node:child_process';
import * as fs from 'node:fs';
import * as path from 'node:path';
import * as readline from 'node:readline';
import * as vscode from 'vscode';
import { discoveredJava } from '../../java';
import { EcstasyMcpServers, MCP_SERVER_LABEL, mcpServerDefinitions } from '../../mcp-server';
import { waitFor } from '../wait';

const PUBLISHER_AND_NAME = 'xtclang.xtc-language';

/** A JSON-RPC message of the server's: an answer has the id of its request. */
type Message = { id?: number; result?: Record<string, unknown>; error?: unknown };

suite('MCP server definition', function () {
    // the server's JVM starts in a few seconds; each answer has the suite's 30 s bound
    this.timeout(120_000);

    test('none without a folder', () => {
        assert.deepStrictEqual(mcpServerDefinitions('lsp-server.jar', [], '1.0.0'), []);
    });

    test('one over the workspace folder, whose command line starts a server that serves it', async () => {
        const extension = vscode.extensions.getExtension(PUBLISHER_AND_NAME);
        assert.ok(extension, `extension ${PUBLISHER_AND_NAME} not found`);
        await extension.activate();
        const version: string = extension.packageJSON.version;
        const serverJar = path.join(extension.extensionPath, 'server', 'lsp-server.jar');
        const folder = vscode.workspace.workspaceFolders![0].uri.fsPath;
        const java = await discoveredJava();
        assert.ok(java, 'no Java 25 is installed');
        const servers = new EcstasyMcpServers(serverJar, version, async () => java);
        try {
            const definitions = servers.provideMcpServerDefinitions();
            assert.deepStrictEqual(definitions.map(it => [it.label, it.version, it.args.slice(-2)]),
                [[MCP_SERVER_LABEL, version, ['--mcp', folder]]]);
            const server = await servers.resolveMcpServerDefinition(definitions[0]);
            assert.ok(server, 'the definition did not resolve');
            assert.strictEqual(server.command, java);

            const child = spawn(server.command, server.args, { stdio: ['pipe', 'pipe', 'pipe'] });
            const answers = new Map<number, Message>();
            const others: string[] = [];
            let stderr = '';
            let exit: number | null | undefined;
            child.stderr.on('data', chunk => { stderr += chunk; });
            child.on('exit', code => { exit = code; });
            // standard output carries only MCP's messages
            readline.createInterface({ input: child.stdout }).on('line', line => {
                try {
                    const message = JSON.parse(line) as Message;
                    if (message.id !== undefined) answers.set(message.id, message);
                } catch {
                    others.push(line);
                }
            });
            const send = (message: object) => child.stdin.write(JSON.stringify({ jsonrpc: '2.0', ...message }) + '\n');
            const request = async (id: number, method: string, params: object): Promise<Record<string, unknown>> => {
                send({ id, method, params });
                const answer = await waitFor(async () => answers.get(id), it => it !== undefined || exit !== undefined,
                    `the MCP server's answer to ${method}`);
                assert.ok(answer?.result, `${method}: ${JSON.stringify(answer)}; the server's standard error:\n${stderr}`);
                return answer.result;
            };
            try {
                const initialized = await request(1, 'initialize', {
                    protocolVersion: '2025-11-25', capabilities: {}, clientInfo: { name: 'xtc-extension-test', version }
                });
                assert.strictEqual(initialized.protocolVersion, '2025-11-25');
                send({ method: 'notifications/initialized' });
                const tools = (await request(2, 'tools/list', {})).tools as { name: string }[];
                assert.strictEqual(tools[0]?.name, 'xtc_status');
                const status = (await request(3, 'tools/call', { name: 'xtc_status', arguments: {} })).content as { text: string }[];
                assert.ok(status[0].text.includes(`Workspace folders: ${fs.realpathSync(folder)}.`), status[0].text);
                child.stdin.end();
                await waitFor(async () => exit, code => code !== undefined, 'the MCP server to end with its input');
                assert.strictEqual(exit, 0, stderr);
                assert.deepStrictEqual(others, []);
            } finally {
                if (exit === undefined) child.kill();
            }
        } finally {
            servers.dispose();
        }
    });
});
