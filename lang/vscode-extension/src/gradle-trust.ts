import * as fs from 'node:fs/promises';
import * as path from 'node:path';
import * as vscode from 'vscode';

import { within } from './gradle-root';

const ALLOWED = 'xtc.allowedGradleRoots';

/** The question that is open or was last, after which the next is asked, if its answer does not settle that one too. */
let last: Promise<unknown> = Promise.resolve();

/**
 * Whether the server may run the Gradle build in the directory [root], a file URI, and with it that build's scripts: in a
 * trusted window, a build in one of its [folders]. For one outside them, as one that includes a folder's build, which the
 * trust in the folder does not cover, the user is asked once, by [ask], and a yes is kept in [state]. Not once [token] is
 * canceled, as nothing waits for the answer then.
 */
export async function mayRunGradle(root: string, state: vscode.Memento, token?: vscode.CancellationToken,
    folders: readonly vscode.WorkspaceFolder[] = vscode.workspace.workspaceFolders ?? [], ask = confirm): Promise<boolean> {
    if (!vscode.workspace.isTrusted) return false;
    const directory = await real(vscode.Uri.parse(root).fsPath);
    const open = await Promise.all(folders.map(folder => real(folder.uri.fsPath)));
    if (open.some(folder => within(directory, folder))) return true;
    const answer = last.then(async () => {
        const allowed = state.get<string[]>(ALLOWED, []);
        if (allowed.includes(directory)) return true;
        if (token?.isCancellationRequested || !await ask(directory)) return false;
        await state.update(ALLOWED, [...allowed, directory]);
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
