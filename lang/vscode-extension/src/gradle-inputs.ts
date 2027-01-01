import { fileURLToPath } from 'node:url';
import * as vscode from 'vscode';
import type { LanguageClient } from 'vscode-languageclient/node';

import { gradleWrapper, runTestProcess } from './debug-adapter';

/** The Gradle tasks that make what modules are compiled from, as the server asks for them with `xtc/makeInputs`. */
export interface MakeInputsParams {
    /** The directory that Gradle runs in, a file URI. */
    root: string;
    tasks: string[];
    modules: string[];
}

export interface MakeInputsResult {
    exitCode?: number;
    /** The end of what Gradle printed, when it failed. */
    output?: string;
}

/** How many lines of a failed Gradle's output the answer has of each stream: its errors last, which say what went wrong. */
const SHOWN_LINES = 30;

let channel: vscode.OutputChannel | undefined;

/** Has [client]'s server ask for the inputs of the modules that it is about to compile. */
export function attachGradleInputs(client: LanguageClient): vscode.Disposable {
    return client.onRequest('xtc/makeInputs', (params: MakeInputsParams, token: vscode.CancellationToken) => makeInputs(params, token));
}

/**
 * Runs the tasks with the build's Gradle wrapper, under a notification that can stop them and with their output in the
 * channel "Ecstasy Gradle Inputs", until they end. The server's cancel, as when the build's terminal closes, stops them too.
 */
export async function makeInputs(params: MakeInputsParams, token: vscode.CancellationToken): Promise<MakeInputsResult> {
    if (!vscode.workspace.isTrusted) {
        throw new Error('Trust this workspace to run its Gradle build.');
    }
    const shown = channel ??= vscode.window.createOutputChannel('Ecstasy Gradle Inputs');
    const args = [...params.tasks, '--console=plain'];
    shown.appendLine(`> ${gradleWrapper()} ${args.join(' ')}`);
    const printed = { output: [] as string[], errors: [] as string[] };
    return vscode.window.withProgress({
        location: vscode.ProgressLocation.Notification,
        title: `Ecstasy: making the inputs of ${params.modules.join(', ')} with Gradle`,
        cancellable: true,
    }, async (_, stopped) => {
        const cancellation = new vscode.CancellationTokenSource();
        const stops = [token, stopped].map(each => each.onCancellationRequested(() => cancellation.cancel()));
        try {
            const exitCode = await runTestProcess(gradleWrapper(), args, fileURLToPath(params.root), (line, error) => {
                shown.appendLine(line);
                (error ? printed.errors : printed.output).push(line);
            }, cancellation.token);
            const end = [printed.output, printed.errors].flatMap(lines => lines.slice(-SHOWN_LINES)).join('\n').trim();
            return exitCode === 0 ? { exitCode } : { exitCode, output: end };
        } finally {
            stops.forEach(stop => stop.dispose());
            cancellation.dispose();
        }
    });
}
