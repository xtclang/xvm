import { randomUUID } from 'node:crypto';
import * as vscode from 'vscode';
import type { LanguageClient } from 'vscode-languageclient/node';

import { type ExecutionUpdate, ProgramTerminal, trackRun } from './embedded-execution';
import { noticeMissingTask } from './gradle-projects';
import { LineSplitter } from './test-events';

type ClientAccess = () => LanguageClient | undefined;

/** A Gradle command that the language server runs: its tasks and options, for the build in the directory [root]. */
export interface GradleCommand {
    readonly root: string;
    readonly args: readonly string[];
}

/** Asks the server to run [command] as the run [runId], whose output and exit go to that run's session. */
function requestGradle(client: LanguageClient, command: GradleCommand, runId: string): Promise<void> {
    return client.sendRequest<void>('xtc/runGradle', { root: vscode.Uri.file(command.root).toString(), arguments: command.args, runId });
}

/** Gradle's [args] as a run shows them. */
export function describeGradle(args: readonly string[]): string {
    return `gradle ${args.join(' ')}`;
}

/** The terminal of a task that runs Gradle; [exit] has its exit code once Gradle has ended. */
class GradleTerminal extends ProgramTerminal {
    private readonly errors = new LineSplitter();

    constructor(client: ClientAccess, kind: ExecutionUpdate['kind'], label: string, private readonly root: string | undefined,
                private readonly args: readonly string[], private readonly exit: (exitCode: number) => void) {
        super(client, kind, label);
    }

    protected introduce(): void {
        this.line(describeGradle(this.args));
    }

    protected async start(client: LanguageClient, runId: string): Promise<string | undefined> {
        if (this.root === undefined) return 'Open the folder of the Gradle build to run it.';
        await requestGradle(client, { root: this.root, args: this.args }, runId);
        return undefined;
    }

    override output(text: string, error?: boolean): void {
        if (error) this.errors.feed(text).forEach(noticeMissingTask);
        super.output(text);
    }

    protected override finish(exitCode: number): void {
        super.finish(exitCode);
        this.exit(exitCode);
    }
}

/** What a task runs to run Gradle with [args] in [root], none in a window without folders; [exit] has its exit code. */
export function gradleExecution(client: ClientAccess, kind: ExecutionUpdate['kind'], label: string, root: string | undefined, args: readonly string[],
    exit: (exitCode: number) => void = () => undefined): vscode.CustomExecution {
    return new vscode.CustomExecution(async () => new GradleTerminal(client, kind, label, root, args, exit));
}

/**
 * Runs [command] without a terminal, as a test run does, and gives its output to [output] in lines, with whether each came
 * from its standard error; answers with its exit code once Gradle has ended. [token] stops it.
 */
export function runGradle(client: LanguageClient | undefined, command: GradleCommand, output: (line: string, error: boolean) => void,
    token: vscode.CancellationToken): Promise<number> {
    if (!client?.isRunning()) {
        output('The Ecstasy language server is not running.', true);
        return Promise.resolve(1);
    }
    const runId = randomUUID();
    return new Promise(resolve => {
        const streams = [{ lines: new LineSplitter(), error: false }, { lines: new LineSplitter(), error: true }];
        const take = (lines: string[], error: boolean) => lines.forEach(line => {
            if (error) noticeMissingTask(line);
            output(line, error);
        });
        const end = (exitCode: number, error?: string) => {
            session.dispose();
            stop.dispose();
            streams.forEach(stream => take(stream.lines.flush(), stream.error));
            if (error) output(error, true);
            resolve(exitCode);
        };
        const session = trackRun(runId, {
            output: (text, error = false) => take(streams[error ? 1 : 0].lines.feed(text), error),
            exited: (exitCode, error) => end(exitCode ?? 1, error),
        });
        const stop = token.onCancellationRequested(() => {
            void client.sendRequest<boolean>('xtc/stopRun', { runId }).then(undefined, () => undefined);
        });
        requestGradle(client, command, runId).catch((error: unknown) => end(1, error instanceof Error ? error.message : String(error)));
    });
}
