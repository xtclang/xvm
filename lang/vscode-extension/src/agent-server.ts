// The language server's tools for the coding agents that VS Code does not host, such as Claude Code in its terminal, while
// the user has them on (xtc.agents.http): the window's server serves them over HTTP on this machine (xtc/agentServer), and
// the terminals that open from then on have its address and token in their environment, so that no file holds either.

import { randomBytes } from 'node:crypto';
import * as vscode from 'vscode';
import type { LanguageClient } from 'vscode-languageclient/node';

/** The environment variables of a terminal that say where the tools are, and the token that a request must carry. */
const ADDRESS = 'XTC_MCP_URL';
const TOKEN = 'XTC_MCP_TOKEN';

/** What the server that runs now serves. */
let current: AgentServer | undefined;

/**
 * What one start of the language server serves over [connection], with a token of its own: an agent goes on sending the
 * token to the address of a server that has ended, where another program, also another user's, may listen by then.
 */
class AgentServer {
    readonly token = randomBytes(32).toString('hex');

    /** The last change of what is served, which the next one waits for. */
    private last = Promise.resolve();

    constructor(private readonly connection: LanguageClient, readonly environment: vscode.EnvironmentVariableCollection) {}

    /** Serves the tools as the settings have it when the change before is done, and tells the terminals. */
    update(): Promise<void> {
        this.last = this.last.catch(() => undefined).then(async () => {
            const settings = vscode.workspace.getConfiguration('xtc.agents');
            const params = settings.get<boolean>('http', false) ? { token: this.token, groups: settings.get<string[]>('toolGroups', []) } : {};
            const { url } = await this.connection.sendRequest<{ url?: string | null }>('xtc/agentServer', params);
            if (current !== this) return;
            if (url) {
                // a window that is opened again starts another server
                this.environment.persistent = false;
                this.environment.description = 'The address of the Ecstasy tools for coding agents (`xtc.agents.http`)';
                this.environment.replace(ADDRESS, url);
                this.environment.replace(TOKEN, this.token);
            } else {
                this.environment.clear();
            }
        });
        return this.last;
    }
}

/** Has the server that [connection] just started serve the tools, if the settings have it so. */
export function attachAgentServer(connection: LanguageClient, environment: vscode.EnvironmentVariableCollection): Promise<void> {
    current = new AgentServer(connection, environment);
    return current.update();
}

/** Has the server that runs, if one does, follow a change of the settings. */
export async function updateAgentServer(): Promise<void> {
    await current?.update();
}

/** Takes the address and the token of a server that stops from the terminals that open from now on. */
export function forgetAgentServer(): void {
    current?.environment.clear();
    current = undefined;
}

/** [text] without the token, for a trace of the messages to the server, which a log keeps. */
export function withoutToken(text: string): string {
    return current ? text.split(current.token).join('<token>') : text;
}
