import * as vscode from 'vscode';

import { realPath } from './embedded-execution';
import { within } from './gradle-root';

const ALLOWED = 'xtc.allowedGradleRoots';

/**
 * Whether the server may run the Gradle build in the directory [root], a file URI, and with it that build's scripts: in a
 * trusted window, a build in one of its [folders]. For one outside them, as one that includes a folder's build, which the
 * trust in the folder does not cover, the user is asked once, by [ask], and a yes is kept in [state].
 */
export async function mayRunGradle(root: string, state: vscode.Memento,
    folders: readonly vscode.WorkspaceFolder[] = vscode.workspace.workspaceFolders ?? [], ask = confirm): Promise<boolean> {
    if (!vscode.workspace.isTrusted) return false;
    const directory = realPath(vscode.Uri.parse(root).fsPath);
    const allowed = () => state.get<string[]>(ALLOWED, []);
    if (folders.some(folder => within(directory, realPath(folder.uri.fsPath))) || allowed().includes(directory)) return true;
    if (!await ask(directory)) return false;
    await state.update(ALLOWED, [...allowed(), directory]);
    return true;
}

async function confirm(directory: string): Promise<boolean> {
    const run = 'Run Gradle';
    return await vscode.window.showWarningMessage(`Run the Gradle build in ${directory}?`, {
        modal: true, detail: 'It is outside the folders of this window. Its build scripts can run any code.',
    }, run) === run;
}
