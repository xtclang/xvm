import * as assert from 'node:assert';
import { chmod, mkdtemp, realpath, rm, writeFile } from 'node:fs/promises';
import { tmpdir } from 'node:os';
import * as path from 'node:path';
import { pathToFileURL } from 'node:url';
import * as vscode from 'vscode';

import { makeInputs } from '../../gradle-inputs';

/** The Gradle run that makes an embedded build's inputs, with a script in the place of the build's Gradle wrapper. */
suite('Gradle inputs', () => {
    let root: string;

    setup(async function () {
        if (process.platform === 'win32') this.skip(); // the wrapper here is a shell script
        root = await realpath(await mkdtemp(path.join(tmpdir(), 'xtc-inputs-')));
    });

    teardown(async () => {
        if (root) await rm(root, { recursive: true });
    });

    const make = async (script: string) => {
        const wrapper = path.join(root, 'gradlew');
        await writeFile(wrapper, `#!/bin/sh\n${script}\n`);
        await chmod(wrapper, 0o755);
        return makeInputs({ root: pathToFileURL(root).toString(), tasks: [':ui:prepareXtcInputs'], modules: ['Ui'] },
            new vscode.CancellationTokenSource().token);
    };

    test('runs the tasks in the build\'s own directory', async () => {
        assert.deepStrictEqual(await make(`[ "$(pwd -P) $*" = "${root} :ui:prepareXtcInputs --console=plain" ]`), { exitCode: 0 });
    });

    test('answers a failure with the exit code and the end of what Gradle printed', async () => {
        const result = await make('echo "yarn: command not found" >&2; for i in $(seq 1 100); do echo line $i; done; exit 3');
        assert.strictEqual(result.exitCode, 3);
        assert.ok(result.output?.endsWith('line 100\nyarn: command not found'), result.output);
        assert.ok(!result.output?.includes('line 1\n'), result.output);
    });
});
