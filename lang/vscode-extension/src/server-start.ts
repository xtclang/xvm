import { type LanguageClient, State } from 'vscode-languageclient/node';

/** The start or restart of the language server that is under way, if any. */
let underWay: Promise<void> | undefined;

/** Takes [start], of the language server, as the one that [readyClient] waits for, until it has ended; answers it. */
export function serverStarts(start: Promise<void>): Promise<void> {
    underWay = start;
    const ended = () => { if (underWay === start) underWay = undefined; };
    start.then(ended, ended);
    return start;
}

/** Whether the language server starts or restarts, also by itself after a crash. */
export function serverStarting(client: LanguageClient | undefined): boolean {
    return underWay !== undefined || client?.state === State.Starting;
}

/**
 * The language server's [client], once a start or restart of the server that is under way has ended, as what the user runs
 * then would otherwise fail; undefined where the server does not run.
 */
export async function readyClient(client: () => LanguageClient | undefined): Promise<LanguageClient | undefined> {
    while (!client()?.isRunning() && serverStarting(client())) {
        // whoever started it says why it failed
        await (underWay ?? client()?.start())?.catch(() => undefined);
    }
    const ready = client();
    return ready?.isRunning() ? ready : undefined;
}
