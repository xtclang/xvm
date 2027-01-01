import * as assert from 'node:assert';
import * as fs from 'node:fs';
import * as os from 'node:os';
import * as path from 'node:path';
import * as vscode from 'vscode';
import type { LanguageClient } from 'vscode-languageclient/node';
import { buildModeChoices, buildModeStatusText, embeddedUnavailable } from '../../build-mode-selection';
import {
    attachEmbeddedExecution, buildMode, compileMode, forgetFolders, forgetReplacedLibraries, gradleNotice, gradleReason, gradleReasonIn, GRADLE_NOT_USED,
    hasGradleBuild, type Told,
} from '../../embedded-execution';
import { createXtcRunTask, runFolder } from '../../task-provider';

suite('Build mode', () => {
    test('embedded is the default, also for a folder with a Gradle build', () => {
        assert.strictEqual(vscode.workspace.getConfiguration('xtc').inspect<string>('build.mode')?.defaultValue, 'embedded');
        const directory = fs.mkdtempSync(path.join(os.tmpdir(), 'xtc-build-mode-'));
        try {
            const folder: vscode.WorkspaceFolder = { uri: vscode.Uri.file(directory), name: 'gradle', index: 0 };
            assert.strictEqual(hasGradleBuild(folder), false);
            fs.writeFileSync(path.join(directory, 'settings.gradle.kts'), '');
            assert.strictEqual(hasGradleBuild(folder), true);
            assert.strictEqual(buildMode(folder), 'embedded');
            assert.ok(GRADLE_NOT_USED.includes('only xtcRun\'s method, arguments and JVM options'), GRADLE_NOT_USED);
            assert.ok(GRADLE_NOT_USED.includes('Ecstasy: Select Build Mode'), GRADLE_NOT_USED);
        } finally {
            fs.rmSync(directory, { recursive: true, force: true });
        }
    });
    test('a replaced library reaches only the folders the server names', () => {
        const root = fs.mkdtempSync(path.join(os.tmpdir(), 'xtc-replaced-'));
        try {
            const xdk = path.join(root, 'xdk');
            const other = path.join(root, 'other');
            [xdk, other].forEach(folder => fs.mkdirSync(folder));
            // the server names its folders canonically, as file URIs with a trailing slash
            const uri = `${vscode.Uri.file(fs.realpathSync.native(xdk)).toString()}/`;
            const reason = 'replaces the bundled libraries json.xtclang.org with its own modules';
            const scope = { libraries: ['json.xtclang.org'], folders: [uri], reasons: { [uri]: reason } };
            assert.strictEqual(gradleReasonIn(xdk, scope), reason);
            assert.strictEqual(gradleReasonIn(other, scope), undefined);
            // a server that gives no reason, as an older one, replaces the libraries for the folders it names
            assert.strictEqual(gradleReasonIn(xdk, { ...scope, reasons: {} }), reason);
            // no folders: every folder, as from a server that names none
            assert.strictEqual(gradleReasonIn(other, { libraries: ['json.xtclang.org'], folders: [], reasons: {} }), reason);
        } finally {
            fs.rmSync(root, { recursive: true, force: true });
        }
    });
    test('the notice tells of each folder that builds with Gradle once while it is in the window, and of the workspace once', () => {
        const root = fs.mkdtempSync(path.join(os.tmpdir(), 'xtc-notice-'));
        try {
            // the server names its folders canonically, as file URIs with a trailing slash
            const [first, second] = ['first', 'second'].map(name => {
                fs.mkdirSync(path.join(root, name));
                return fs.realpathSync.native(path.join(root, name));
            });
            const uri = (folder: string) => `${vscode.Uri.file(folder).toString()}/`;
            const reason = 'builds with XDK 0.5.0, not the bundled XDK 0.4.4';
            const all = (folders: string[]) => Object.fromEntries(folders.map(folder => [uri(folder), reason]));
            const scope = (...folders: string[]) => ({ libraries: [], folders: folders.map(uri), reasons: all(folders), buildReasons: all(folders) });
            const told: Told = new Map();
            const window = new Set([first, second]);
            assert.match(gradleNotice(scope(first), told, window) ?? '', /^The folder first builds with XDK 0\.5\.0, not the bundled XDK 0\.4\.4, and .* use Gradle\.$/);
            // once, also after a server's restart, which says it again
            assert.strictEqual(gradleNotice(scope(first), told, window), undefined);
            // a reason that comes after another folder's: that folder alone
            const later = gradleNotice(scope(first, second), told, window) ?? '';
            assert.match(later, /^The folder second builds/);
            assert.ok(!later.includes('The folder first'), later);
            // a folder that leaves the window and comes into it again
            assert.strictEqual(gradleNotice(scope(second), told, new Set([second])), undefined);
            assert.match(gradleNotice(scope(first, second), told, window) ?? '', /^The folder first builds/);
            // also when the server says nothing while it is out of the window, as while the server is stopped, or before the
            // server's notice for the window's new folders: the window's change of its folders forgets it
            forgetFolders(told, [{ uri: vscode.Uri.file(path.join(root, 'first')), name: 'first', index: 0 }]);
            assert.match(gradleNotice(scope(first, second), told, window) ?? '', /^The folder first builds/);
            assert.strictEqual(gradleNotice(scope(first, second), told, window), undefined);
            // a folder that the server builds and does not run keeps Gradle for its runs alone, beside one that it does neither for
            const both = gradleNotice({ ...scope(first, second), buildReasons: all([second]) }, new Map(), window) ?? '';
            assert.match(both, /^The folder second builds .* so Ecstasy builds, runs, tests and debug sessions there use Gradle\. The folder first /);
            assert.match(both, /runs only with the bundled XDK, so Ecstasy runs, tests and debug sessions there use Gradle\.$/);
            // told of its runs, a folder is told again once it builds with Gradle too, with the reason of its builds, and then no more
            const runs: Told = new Map();
            const own = { ...scope(first), reasons: { [uri(first)]: 'replaces json' }, buildReasons: {} };
            assert.match(gradleNotice(own, runs, window) ?? '', /^The folder first replaces json, .* so Ecstasy runs, tests/);
            assert.match(gradleNotice({ ...own, buildReasons: all([first]) }, runs, window) ?? '', /^The folder first builds with XDK 0\.5\.0.* so Ecstasy builds, /);
            assert.strictEqual(gradleNotice(own, runs, window), undefined);
            assert.strictEqual(gradleNotice({ ...own, buildReasons: all([first]) }, runs, window), undefined);
            // the workspace's own reason, once
            const libraries = { libraries: ['json.xtclang.org'], folders: [], reasons: {} };
            assert.match(gradleNotice(libraries, told, window) ?? '', /^This workspace replaces the bundled libraries json\.xtclang\.org/);
            assert.strictEqual(gradleNotice(libraries, told, new Set()), undefined);
        } finally {
            fs.rmSync(root, { recursive: true, force: true });
        }
    });
    test('the picker says where the embedded compiler is not available, or for builds only', () => {
        const replaced = 'replaces the bundled libraries json.xtclang.org with its own modules';
        const description = (reason: string | undefined, current = 'gradle', buildReason = reason) =>
            buildModeChoices(current, reason, buildReason).find(choice => choice.mode === 'embedded')?.description;
        assert.match(description(replaced) ?? '', /^Not available: this folder replaces .*json\.xtclang\.org with its own modules$/);
        assert.match(description(replaced, 'embedded') ?? '', /; selected$/);
        assert.strictEqual(description(undefined), undefined);
        assert.match(buildModeChoices('embedded', replaced, undefined)[0].description ?? '', /^Builds only: this folder replaces .*; selected$/);
        assert.strictEqual(description(undefined, 'embedded'), 'Selected');
        assert.strictEqual(buildModeChoices('gradle', replaced, replaced).find(choice => choice.mode === 'gradle')?.description, 'Selected');
        // a choice of it there, by the picker or the settings, warns that the folder keeps using Gradle
        const own = 'replaces the bundled libraries ecstasy.xtclang.org with its own modules';
        assert.match(embeddedUnavailable('xvm', own, false), /cannot build or run xvm, which replaces .*ecstasy\.xtclang\.org.*keeps using Gradle/);
        assert.match(embeddedUnavailable('xvm', own, true), /builds xvm but cannot run it, which replaces .*ecstasy\.xtclang\.org.*keep using Gradle/);
    });
    test('a folder on another XDK than the bundled one builds with Gradle beside one on the bundled XDK, saying which', () => {
        const root = fs.mkdtempSync(path.join(os.tmpdir(), 'xtc-other-xdk-'));
        // the server's notice, as it comes from the connection
        const handlers = new Map<string, (params: unknown) => void>();
        const client = {
            onNotification: (method: string, handler: (params: unknown) => void) => {
                handlers.set(method, handler);
                return new vscode.Disposable(() => handlers.delete(method));
            },
        } as unknown as LanguageClient;
        const attached = attachEmbeddedExecution(client);
        try {
            const [foreign, bundled] = ['foreign', 'bundled'].map((name, index) => {
                fs.mkdirSync(path.join(root, name));
                return { uri: vscode.Uri.file(path.join(root, name)), name, index } satisfies vscode.WorkspaceFolder;
            });
            const uri = `${vscode.Uri.file(fs.realpathSync.native(foreign.uri.fsPath)).toString()}/`;
            const reason = 'builds with XDK 0.5.0, not the bundled XDK 0.4.4';
            handlers.get('xtc/replacedLibraries')?.({ libraries: [], folders: [uri], reasons: { [uri]: reason }, buildReasons: { [uri]: reason } });
            assert.strictEqual(compileMode(foreign), 'gradle');
            assert.strictEqual(gradleReason(foreign), reason);
            assert.strictEqual(buildMode(foreign), 'gradle');
            assert.strictEqual(gradleReason(bundled), undefined);
            assert.strictEqual(buildMode(bundled), 'embedded');
            // the picker, the warning on a choice of the embedded compiler and the status bar say which XDK
            assert.strictEqual(buildModeChoices('embedded', gradleReason(foreign), reason).find(choice => choice.mode === 'embedded')?.description,
                `Not available: this folder ${reason}; selected`);
            assert.match(embeddedUnavailable('foreign', reason, false), /cannot build or run foreign, which builds with XDK 0\.5\.0, not the bundled XDK 0\.4\.4:/);
            // a run without a folder, as a multi-root workspace's own launch configuration, uses Gradle where one does
            assert.strictEqual(gradleReason(undefined), reason);
            assert.strictEqual(buildMode(undefined), 'gradle');
            // a run task of tasks.json, which names no module file, takes its own folder's mode, not the first folder's
            const run = (scope: vscode.WorkspaceFolder) => createXtcRunTask({ type: 'xtc', moduleName: 'App' }, () => undefined, scope).execution;
            assert.ok(run(foreign) instanceof vscode.ShellExecution, 'the foreign folder runs App with Gradle');
            assert.ok(!(run(bundled) instanceof vscode.ShellExecution), 'the bundled folder runs App embedded');
            assert.strictEqual(runFolder(undefined, foreign), foreign);
            // Run Module with a module name typed in: the only folder of the window, or none of several
            const open = vscode.workspace.workspaceFolders ?? [];
            assert.strictEqual(runFolder(undefined), open.length === 1 ? open[0] : undefined);
            assert.strictEqual(gradleReasonIn(undefined, { libraries: [], folders: [], reasons: {} }), undefined);
            // a folder whose modules replace libraries: the server builds it, and Gradle runs it
            handlers.get('xtc/replacedLibraries')?.({ libraries: ['json.xtclang.org'], folders: [uri], reasons: { [uri]: 'replaces json' } });
            assert.strictEqual(compileMode(foreign), 'embedded');
            assert.strictEqual(buildMode(foreign), 'gradle');
            // a stopped server builds no folder with Gradle any more
            forgetReplacedLibraries();
            assert.strictEqual(buildMode(undefined), 'embedded');
            assert.strictEqual(buildMode(foreign), 'embedded');
        } finally {
            forgetReplacedLibraries();
            attached.dispose();
            fs.rmSync(root, { recursive: true, force: true });
        }
    });
    test('the status bar names the effective mode', () => {
        assert.strictEqual(buildModeStatusText('embedded'), '$(tools) Embedded build');
        assert.strictEqual(buildModeStatusText('gradle'), '$(tools) Gradle build');
    });
    test('Select Build Mode stores the choice for the folder and refuses unknown modes', async () => {
        const folder = vscode.workspace.workspaceFolders?.[0];
        assert.ok(folder, 'the test window opens a folder');
        const settings = () => vscode.workspace.getConfiguration('xtc', folder.uri);
        const before = settings().inspect<string>('build.mode')?.workspaceValue;
        try {
            await vscode.commands.executeCommand('xtc.selectBuildMode', 'gradle', folder.uri);
            assert.strictEqual(settings().get('build.mode'), 'gradle');
            assert.strictEqual(buildMode(folder), 'gradle');
            await vscode.commands.executeCommand('xtc.selectBuildMode', 'auto', folder.uri);
            assert.strictEqual(settings().get('build.mode'), 'auto');
            await assert.rejects(async () => vscode.commands.executeCommand('xtc.selectBuildMode', 'maven', folder.uri), /maven/);
            assert.strictEqual(settings().get('build.mode'), 'auto');
        } finally {
            await settings().update('build.mode', before, vscode.ConfigurationTarget.Workspace);
        }
    });
});
