// The language server's tools for the coding agents that VS Code hosts, such as Copilot's agent mode. package.json
// declares them, as the server's build defines them (scripts/agent-tools.cjs), and each call goes to the editor's own
// server (xtc/agentTool), so an agent sees what is typed and not saved.

import * as vscode from 'vscode';

/** A tool as package.json declares it under `contributes.languageModelTools`, as far as a call needs it. */
interface DeclaredTool {
    name: string;
    displayName: string;
    tags: string[];
}

/** What `xtc/agentTool` answers. */
interface AgentToolResult {
    text: string;
    isError: boolean;
}

/** The connection to the server, as far as a tool needs it. */
interface AgentToolConnection {
    sendRequest<R>(method: string, params: unknown, token: vscode.CancellationToken): Promise<R>;
}

/** The tag of a tool that changes nothing. */
const READ_ONLY = 'read-only';

/** What starts the tag that names the group of a tool that is off until the user turns the group on. */
const GROUP = 'group:';

/** One of the server's tools, whose calls [connection] takes. */
class AgentTool implements vscode.LanguageModelTool<object> {
    private readonly readOnly: boolean;
    private readonly group: string | undefined;

    constructor(private readonly tool: DeclaredTool, private readonly connection: () => AgentToolConnection | undefined) {
        this.readOnly = tool.tags.includes(READ_ONLY);
        this.group = tool.tags.find(tag => tag.startsWith(GROUP))?.slice(GROUP.length);
    }

    /** Has VS Code ask the user before a tool that writes files or runs code, with what the agent gives it. */
    prepareInvocation({ input }: vscode.LanguageModelToolInvocationPrepareOptions<object>): vscode.PreparedToolInvocation {
        if (this.readOnly) return {};
        const message = new vscode.MarkdownString().appendCodeblock(JSON.stringify(input, null, 2), 'json');
        return { confirmationMessages: { title: `${this.tool.displayName}?`, message } };
    }

    async invoke({ input }: vscode.LanguageModelToolInvocationOptions<object>, token: vscode.CancellationToken)
        : Promise<vscode.LanguageModelToolResult> {
        // VS Code's agents don't get a tool that is off, but another extension can call it
        if (this.group && !vscode.workspace.getConfiguration('xtc.agents').get<string[]>('toolGroups', []).includes(this.group)) {
            throw new Error(`${this.tool.name} is off. The user turns it on by adding "${this.group}" to the setting xtc.agents.toolGroups.`);
        }
        const connection = this.connection();
        if (!connection) throw new Error('The Ecstasy language server is not running; opening an Ecstasy file starts it.');
        // the tool writes the files, or runs code from them
        if (!this.readOnly && !await vscode.workspace.saveAll(false)) {
            throw new Error(`VS Code could not save every open file, so ${this.tool.name} did not run. The user can save them, or close them.`);
        }
        const { text, isError } = await connection.sendRequest<AgentToolResult>('xtc/agentTool', { name: this.tool.name, arguments: input }, token);
        // VS Code gives the agent the error's message
        if (isError) throw new Error(text);
        return new vscode.LanguageModelToolResult([new vscode.LanguageModelTextPart(text)]);
    }
}

/** Registers the tools that package.json declares; a tool of a group is offered while `xtc.agents.toolGroups` names the group. */
export function registerAgentTools(context: vscode.ExtensionContext, connection: () => AgentToolConnection | undefined): void {
    const tools: DeclaredTool[] = context.extension.packageJSON.contributes.languageModelTools;
    context.subscriptions.push(...tools.map(tool => vscode.lm.registerTool(tool.name, new AgentTool(tool, connection))));
}
