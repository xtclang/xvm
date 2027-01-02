import * as fs from 'node:fs/promises';
import * as path from 'node:path';
import * as vscode from 'vscode';

import { within } from './gradle-root';

const ALLOWED = 'xtc.allowedGradleRoots';

/** The question that is open or was last, after which the next is asked. */
let last: Promise<unknown> = Promise.resolve();

/** The requests without an answer yet, by their root, each with the tokens of all that wait for its answer. */
const open = new Map<string, { answer: Promise<boolean>; tokens: (vscode.CancellationToken | undefined)[] }>();

/**
 * Whether the server may run the Gradle build in the directory [root], a file URI, and with it that build's scripts: in a
 * trusted window, a build in one of its [folders]. For one outside them, as one that includes a folder's build, which the
 * trust in the folder does not cover, the user is asked, by [ask], once for all that wait for the answer, and a yes is kept
 * in [state]. Not once the [token] of each of them is canceled.
 */
export async function mayRunGradle(root: string, state: vscode.Memento, token?: vscode.CancellationToken,
    folders: readonly vscode.WorkspaceFolder[] = vscode.workspace.workspaceFolders ?? [], ask = confirm): Promise<boolean> {
    if (!vscode.workspace.isTrusted) return false;
    const asked = open.get(root);
    if (asked) {
        asked.tokens.push(token);
        return asked.answer;
    }
    const tokens = [token];
    const answer = decide(root, state, folders, directory => tokens.every(each => each?.isCancellationRequested) ? Promise.resolve(false) : ask(directory))
        .finally(() => open.delete(root));
    open.set(root, { answer, tokens });
    return answer;
}

async function decide(root: string, state: vscode.Memento, folders: readonly vscode.WorkspaceFolder[],
    ask: (directory: string) => Promise<boolean>): Promise<boolean> {
    const directory = await real(vscode.Uri.parse(root).fsPath);
    const trusted = await Promise.all(folders.map(folder => real(folder.uri.fsPath)));
    if (trusted.some(folder => within(directory, folder))) return true;
    const allowed = () => state.get<string[]>(ALLOWED, []);
    if (allowed().includes(directory)) return true;
    const answer = last.then(async () => {
        if (!await ask(directory)) return false;
        await state.update(ALLOWED, [...allowed(), directory]);
        return true;
    });
    last = answer.catch(() => undefined);
    return answer;
}

/** The real path of [file], not looked up on the extension host's thread, as it may be on a slow disk. */
async function real(file: string): Promise<string> {
    return fs.realpath(file).catch(() => path.resolve(file));
}

async function confirm(directory: string): Promise<boolean> {
    const run = 'Run Gradle';
    return await vscode.window.showWarningMessage(`Run the Gradle build in ${directory}?`, {
        modal: true, detail: 'It is outside the folders of this window. Its build scripts can run any code.',
    }, run) === run;
}
