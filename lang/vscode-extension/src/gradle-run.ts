import * as vscode from 'vscode';
import type { LanguageClient } from 'vscode-languageclient/node';

import { type ExecutionUpdate, followRun, ProgramTerminal, type RunEnd } from './embedded-execution';
import { gradleProjects, gradleTask, noticeMissingTask } from './gradle-projects';
import { LineSplitter, REPORT, type TestSelection } from './test-events';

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
    /** Gradle reports its end, which may take longer, as it first ends what its tasks run. */
    protected override readonly stopLimitMs = undefined;

    constructor(client: ClientAccess, kind: ExecutionUpdate['kind'], label: string, private readonly root: string | undefined,
                private readonly args: readonly string[], private readonly exit: (exitCode: number) => void, runId?: string) {
        super(client, kind, label, runId);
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

/** What a task runs to run Gradle with [args] in [root], none in a window without folders, as the run [runId], if given; [exit] has its exit code. */
export function gradleExecution(client: ClientAccess, kind: ExecutionUpdate['kind'], label: string, root: string | undefined, args: readonly string[],
    exit: (exitCode: number) => void = () => undefined, runId?: string): vscode.CustomExecution {
    return new vscode.CustomExecution(async () => new GradleTerminal(client, kind, label, root, args, exit, runId));
}

/** As [gradleExecution], for a task whose [command] is known only once it runs. */
export function gradleExecutionOf(client: ClientAccess, kind: ExecutionUpdate['kind'], label: string,
    command: () => Promise<{ root: string | undefined; args: readonly string[] }>): vscode.CustomExecution {
    return new vscode.CustomExecution(async () => {
        const { root, args } = await command();
        return new GradleTerminal(client, kind, label, root, args, () => undefined);
    });
}

/** A module that Gradle runs, its [method] with [args], or with [tests] those of it, all of them for none. */
export interface ModuleRun {
    readonly module: string;
    readonly method?: string;
    readonly args?: readonly string[];
    readonly tests?: readonly TestSelection[];
}

/**
 * Gradle's `runXtc` of [run]'s module, which takes the module's arguments comma-separated, or its `testXtc`, with xunit's
 * `json` report, in the module's Gradle project from [projects], the imported model's, by its path in the build tree.
 */
export function gradleArguments({ module, method, args = [], tests }: ModuleRun, projects = gradleProjects()): string[] {
    const options: Record<string, string> = { package: 'test-package', class: 'test-class', test: 'test-method' };
    return [
        gradleTask(module, tests ? 'testXtc' : 'runXtc', projects),
        ...(module ? [`--module=${module}`] : []),
        ...(tests
            ? [...tests.flatMap(test => options[test.kind] ? [`--${options[test.kind]}=${test.selector}`] : []), `--test-report=${REPORT}`]
            : [...(method ? [`--method=${method}`] : []), ...(args.length > 0 ? [`--args=${args.join(',')}`] : [])]),
    ];
}

/**
 * Runs [command] without a terminal, as a test run does, and gives its output to [output] in lines, with whether each came
 * from its standard error; answers with how it ended once Gradle has, whose reason [output] has had. [token] stops it.
 */
export async function runGradle(client: LanguageClient | undefined, command: GradleCommand, output: (line: string, error: boolean) => void,
    token: vscode.CancellationToken): Promise<RunEnd> {
    if (!client?.isRunning()) {
        const error = 'The Ecstasy language server is not running.';
        output(error, true);
        return { started: false, exitCode: 1, error };
    }
    const streams = { output: new LineSplitter(), error: new LineSplitter() };
    const take = (lines: string[], error: boolean) => lines.forEach(line => {
        if (error) noticeMissingTask(line);
        output(line, error);
    });
    const session = { output: (text: string, error = false) => take((error ? streams.error : streams.output).feed(text), error) };
    const end = await followRun(client, session, token, async runId => {
        await requestGradle(client, command, runId);
        return undefined;
    });
    take(streams.output.flush(), false);
    take(streams.error.flush(), true);
    if (end.error) output(end.error, true);
    return end;
}
