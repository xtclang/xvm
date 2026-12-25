// The Ecstasy MCP server, which VS Code offers the coding agents it hosts, such as Copilot's agent mode. It is the
// bundled server jar's --mcp mode over the workspace's folders: a process of its own, with its own language server,
// beside the one that the editor talks to.

import * as vscode from 'vscode';

import { buildJvmArgs, findJavaExecutable } from './java';
import { runtimeJvmOptions, runtimeLogArguments, runtimeMemoryOptions } from './runtime-settings';

/** The provider's id, which package.json declares under `contributes.mcpServerDefinitionProviders`. */
export const MCP_PROVIDER = 'xtc.mcpServer';

/** The server's name, as VS Code lists it among the MCP servers. */
export const MCP_SERVER_LABEL = 'Ecstasy';

/** The workspace's folders on disk, which the server serves. */
export function mcpFolders(): string[] {
    return (vscode.workspace.workspaceFolders ?? []).filter(folder => folder.uri.scheme === 'file').map(folder => folder.uri.fsPath);
}

/** The server's arguments: [jvmOptions], the jar of [serverJar], and its MCP mode over [folders]. */
export function mcpServerArgs(serverJar: string, folders: readonly string[], jvmOptions: readonly string[] = []): string[] {
    return [...jvmOptions, ...buildJvmArgs(serverJar), '--mcp', ...folders];
}

/**
 * The servers that VS Code offers for [folders]: one over all of them, or none without a folder. Its Java and the JVM
 * options of the settings come when VS Code starts it ([EcstasyMcpServers.resolveMcpServerDefinition]), as finding Java
 * may download it; [version], the extension's, tells VS Code that the tools may have changed when the extension does.
 */
export function mcpServerDefinitions(serverJar: string, folders: readonly string[], version: string): vscode.McpStdioServerDefinition[] {
    return folders.length === 0 ? [] : [new vscode.McpStdioServerDefinition(MCP_SERVER_LABEL, 'java', mcpServerArgs(serverJar, folders), {}, version)];
}

/**
 * The provider of the server of [serverJar], whose Java [java] finds. A change of the workspace's folders changes the
 * server; a change of the Java settings applies when it next starts.
 */
export class EcstasyMcpServers implements vscode.McpServerDefinitionProvider<vscode.McpStdioServerDefinition>, vscode.Disposable {
    private readonly changed = new vscode.EventEmitter<void>();
    private readonly folders = vscode.workspace.onDidChangeWorkspaceFolders(() => this.changed.fire());
    readonly onDidChangeMcpServerDefinitions = this.changed.event;

    constructor(private readonly serverJar: string, private readonly version: string, private readonly java: () => Promise<string>) {}

    provideMcpServerDefinitions(): vscode.McpStdioServerDefinition[] {
        return mcpServerDefinitions(this.serverJar, mcpFolders(), this.version);
    }

    /** [server] with the Java to start it with and the settings' JVM options, or none once the workspace has no folder. */
    async resolveMcpServerDefinition(server: vscode.McpStdioServerDefinition): Promise<vscode.McpStdioServerDefinition | undefined> {
        const folders = mcpFolders();
        if (folders.length === 0) return undefined;
        const jvmOptions = runtimeJvmOptions();
        server.command = await this.java();
        server.args = mcpServerArgs(this.serverJar, folders, [...runtimeMemoryOptions(jvmOptions), ...jvmOptions, ...runtimeLogArguments()]);
        return server;
    }

    dispose(): void {
        this.folders.dispose();
        this.changed.dispose();
    }
}

/** Offers VS Code the server of [serverJar], with the Java that the language server uses. */
export function registerMcpServers(context: vscode.ExtensionContext, serverJar: string): void {
    const servers = new EcstasyMcpServers(serverJar, context.extension.packageJSON.version, () => findJavaExecutable(context));
    context.subscriptions.push(servers, vscode.lm.registerMcpServerDefinitionProvider(MCP_PROVIDER, servers));
}
