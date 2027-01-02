import * as assert from 'node:assert';
import * as path from 'node:path';
import * as vscode from 'vscode';

import { taskFolder } from '../../embedded-execution';
import { mayRunGradle } from '../../gradle-trust';

/** Which Gradle build a window runs: one in its folders, or one that the user allows, and the one that a task names. */
suite('Gradle builds of a window', () => {
    const folder = (name: string, index = 0): vscode.WorkspaceFolder => ({ uri: vscode.Uri.file(path.resolve('/work', name)), name, index });

    test('a build outside the folders runs once the user allows it, who is asked once', async () => {
        const kept = new Map<string, unknown>();
        const state = { get: (key: string, or: unknown) => kept.get(key) ?? or, update: async (key: string, value: unknown) => { kept.set(key, value); } } as unknown as vscode.Memento;
        const asked: string[] = [];
        const may = (root: string, answer: boolean) => mayRunGradle(vscode.Uri.file(path.resolve('/work', root)).toString(), state, undefined, [folder('outer/inner')],
            async directory => { asked.push(path.basename(directory)); return answer; });
        assert.strictEqual(await may('outer/inner', false), true);
        assert.strictEqual(await may('outer/inner/part', false), true);
        assert.deepStrictEqual(asked, []);
        // two that ask at once get one answer, a no as well, after which the next is asked again
        assert.deepStrictEqual(await Promise.all([may('outer', false), may('outer', true)]), [false, false]);
        assert.deepStrictEqual(await Promise.all([may('outer', true), may('outer', false)]), [true, true]);
        assert.strictEqual(await may('outer', false), true);
        assert.deepStrictEqual(asked, ['outer', 'outer']);
    });

    test('the tasks of two folders have different definitions, and those of the only folder name none', () => {
        const folders = [folder('one'), folder('two', 1)];
        assert.notDeepStrictEqual(taskFolder(folders[0], folders), taskFolder(folders[1], folders));
        assert.deepStrictEqual(taskFolder(folders[0], [folders[0]]), {});
    });
});
