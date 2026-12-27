// Headless integration-test launcher. Downloads (and caches) a VS Code
// build via @vscode/test-electron, then runs the Mocha suite inside that
// VS Code instance with the extension loaded from this build tree.
//
// Invoked by `npm run test:vscode` and by the
// `:lang:vscode-extension:testVscodeExtension` Gradle task.

import { execFileSync } from 'node:child_process';
import * as fs from 'node:fs/promises';
import * as os from 'node:os';
import * as path from 'node:path';
import { runTests } from '@vscode/test-electron';
import { testVSCodeBuild } from './vscodeCache';
import { workbenchPort } from './workbenchPort';

async function main(): Promise<void> {
    // __dirname at runtime resolves to <ext>/out/test, so the extension
    // root and the fixtures directory are two levels up.
    const extensionRoot = path.resolve(__dirname, '..', '..');
    const args = process.argv.slice(2);
    if (args.includes('--project-lifecycle') && args.every(arg => ['--project-lifecycle', '--shared-process'].includes(arg))) {
        await (await import('./runLifecycle.js')).runLifecycle(extensionRoot, args.includes('--shared-process'));
        return;
    }
    if (args.includes('--tour')) {
        await (await import('./runTour.js')).runTour(extensionRoot, args.filter(argument => argument !== '--tour'));
        return;
    }
    if (args.some(argument => !['--settings-persistence', '--playbook', '--multi-root', '--cancel-ui', '--host-checks', '--explorer-move-probe', '--refresh-during-move', '--harness'].includes(argument) && !argument.startsWith('--cases=') && !argument.startsWith('--theme=') && argument !== '--lexical-baseline')) {
        throw new Error('Expected --playbook with optional --cases=ID[,ID], --multi-root, --cancel-ui, --host-checks, --theme=NAME and --lexical-baseline, or --project-lifecycle with optional --shared-process, or --explorer-move-probe with optional --refresh-during-move, or --settings-persistence, or --harness');
    }
    // the harness's own tests alone, which the playbook and the tour run first
    const harness = args.includes('--harness');
    if (harness && args.length !== 1) throw new Error('--harness runs independently');
    const explorerProbe = args.includes('--explorer-move-probe');
    const refreshDuringMove = args.includes('--refresh-during-move');
    if (refreshDuringMove && !explorerProbe) throw new Error('--refresh-during-move requires --explorer-move-probe');
    if (explorerProbe && args.some(argument => !['--explorer-move-probe', '--refresh-during-move'].includes(argument))) {
        throw new Error('Run --explorer-move-probe with only the optional --refresh-during-move flag');
    }
    const persistence = args.includes('--settings-persistence');
    if (persistence && args.length !== 1) throw new Error('--settings-persistence runs independently');
    const playbook = args.includes('--playbook');
    const multiRoot = args.includes('--multi-root');
    const cancelUi = args.includes('--cancel-ui');
    const hostChecks = args.includes('--host-checks');
    const uiPort = await workbenchPort();
    if (multiRoot && !playbook) throw new Error('Use --multi-root with --playbook');
    if (cancelUi && !playbook) throw new Error('Use --cancel-ui with --playbook');
    if (hostChecks && !playbook) throw new Error('Use --host-checks with --playbook');
    const selections = args.filter(argument => argument.startsWith('--cases='));
    if (selections.length > 1 || (selections.length > 0 && !playbook)) {
        throw new Error('Use --cases=ID[,ID] once, with --playbook');
    }
    const selected = playbook
        ? (await import('./playbook/shared.js')).selectedScenarioIds(selections[0]?.slice('--cases='.length))
        : [];
    if (cancelUi && !selected.includes('X145')) throw new Error('--cancel-ui requires X145 in the selected cases');
    const themes = args.filter(argument => argument.startsWith('--theme='));
    const lexicalBaseline = args.includes('--lexical-baseline');
    if (themes.length > 1 || (themes.length > 0 && !playbook)) throw new Error('Use --theme=NAME once, with --playbook');
    const theme = themes[0]?.slice('--theme='.length) ?? 'Default Dark Modern';
    if (themes.length && !(await import('./playbook/shared.js')).catalog.common.themes.vscode.includes(theme)) {
        throw new Error(`Unsupported playbook theme: ${theme}`);
    }
    if (lexicalBaseline && (!playbook || selected.length !== 1 || selected[0] !== 'X277')) {
        throw new Error('--lexical-baseline requires --playbook --cases=X277');
    }
    const extensionTestsPath = path.resolve(__dirname, persistence ? 'settings-persistence' : explorerProbe ? 'explorer-probe' : playbook ? 'playbook' : harness ? 'harness' : 'suite', 'index');
    const { version, executable } = await testVSCodeBuild(extensionRoot);
    console.log(`[vscode-test] Running on VS Code ${version} (${executable})`);
    const reports = path.join(extensionRoot, 'build', 'reports', explorerProbe ? 'explorer-probe' : playbook ? 'compiler-playbook' : harness ? 'harness-tests' : 'extension-tests');
    await fs.mkdir(reports, { recursive: true });
    const runDirectory = await fs.mkdtemp(path.join(reports, 'run-'));
    const extensionDevelopmentPath = explorerProbe ? path.join(runDirectory, 'empty-extension') : extensionRoot;
    if (explorerProbe) {
        await fs.mkdir(extensionDevelopmentPath);
        await fs.writeFile(path.join(extensionDevelopmentPath, 'package.json'), JSON.stringify({
            name: 'explorer-move-probe', publisher: 'local-test', version: '0.0.0', engines: { vscode: `^${version}` }
        }, null, 2) + '\n');
    }
    // Unix-domain sockets inside user-data-dir have a short OS path limit (103 on macOS).
    // Smoke tests also mutate settings; never reuse a profile or the repository fixtures.
    const profile = await fs.mkdtemp(path.join(os.tmpdir(), 'xtc-code-'));
    // Seed the profile before Electron creates the first workbench: no live theme transitions. VS Code's AI
    // features are off, as master's test profile has them: they look for a GitHub account the test instance
    // does not have and log every miss ("[AgentHost] No signed-in session resolved ...").
    // The terminal draws in the page, whose rows the playbook's waits read a task's output from, as the tour's do.
    await fs.mkdir(path.join(profile, 'User'), { recursive: true });
    // A playbook's servers keep their logs and traces whole: a server's are 50 MB by default, of which the oldest files go
    // first; that a server deletes the sessions that have ended, the playbook's keepServerLogs stops.
    await fs.writeFile(path.join(profile, 'User', 'settings.json'),
        JSON.stringify({ 'workbench.colorTheme': theme, 'chat.disableAIFeatures': true, 'terminal.integrated.gpuAcceleration': 'off',
            ...playbook ? { 'xtc.server.logs': { totalSizeMb: 1000 } } : {} }, null, 2));
    const fixturesPath = path.join(runDirectory, 'workspace');
    if (!playbook && !explorerProbe) {
        await fs.cp(path.join(extensionDevelopmentPath, 'src', 'test', 'fixtures'), fixturesPath, {
            recursive: true, filter: source => path.basename(source) !== '.vscode'
        });
    }
    await fs.mkdir(path.join(fixturesPath, '.vscode'), { recursive: true });
    await fs.writeFile(path.join(fixturesPath, '.vscode', 'settings.json'), JSON.stringify({
        'files.autoSave': 'off', 'editor.semanticHighlighting.enabled': true,
        'editor.inlayHints.enabled': 'on',
        '[xtc]': { 'editor.semanticHighlighting.enabled': !lexicalBaseline }
    }, null, 2));
    console.log(`[vscode-test] Reports and isolated workspace: ${runDirectory}`);
    await fs.writeFile(path.join(reports, 'latest-run.txt'), runDirectory + '\n');
    // Folder retirement (X265) and added folders (X366) need an existing workspace container. Converting a
    // single-folder extension-test window into a new workspace would replace the running test host itself.
    const workspaceFile = persistence || multiRoot || selected.some(id => ['X265', 'X366'].includes(id)) ? path.join(runDirectory, 'compiler.code-workspace') : undefined;
    if (workspaceFile) {
        await fs.mkdir(path.join(runDirectory, 'external'), { recursive: true });
        await fs.writeFile(workspaceFile, JSON.stringify({
            folders: [{ path: 'workspace' }, ...(multiRoot ? [{ path: 'external' }] : [])], settings: {}
        }, null, 2) + '\n');
    }

    try {
        for (const phase of persistence ? ['write', 'read'] : ['single']) await runTests({
            vscodeExecutablePath: executable,
            extensionDevelopmentPath,
            extensionTestsPath,
            // --disable-extensions stops third-party extensions (anything that
            // claims `.x` — e.g. Logos parser-generator extensions) from
            // preempting our language registration; that way the test asserts
            // OUR behaviour, not the intersection of the user's installed
            // extensions and ours.
            launchArgs: [workspaceFile ?? fixturesPath, '--disable-extensions',
                `--user-data-dir=${profile}`, '--skip-welcome', '--skip-release-notes',
                `--remote-debugging-port=${uiPort}`, '--remote-debugging-address=127.0.0.1'
            ],
            extensionTestsEnv: {
                // a VS Code terminal that this runs from can have them, and the window's own terminals would inherit them
                XTC_MCP_URL: undefined,
                XTC_MCP_TOKEN: undefined,
                // the user's settings, which a playbook case's cleanup, and the harness's test of it, puts back as it found them
                XTC_TEST_USER_SETTINGS: path.join(profile, 'User', 'settings.json'),
                // the window's CLI control, and the xtc-lsp that a playbook case runs from it, stay out of the user's home
                XTC_EDITOR_CONTROL_DIR: path.join(runDirectory, 'editor-control'),
                ...playbook ? {
                    XTC_PLAYBOOK_REPORT_DIR: runDirectory,
                    XTC_LSP_LOG_DIR: path.join(runDirectory, 'server-logs'),
                    XTC_PLAYBOOK_CASES: selected.join(','),
                    XTC_PLAYBOOK_CANCEL_UI: String(cancelUi),
                    XTC_PLAYBOOK_HOST_CHECKS: String(hostChecks),
                    XTC_PLAYBOOK_UI_PORT: String(uiPort),
                    // A checkout exported without .git, such as the container's, gets them from its caller.
                    XTC_COMMIT: process.env.XTC_COMMIT ?? git(extensionDevelopmentPath, 'rev-parse', 'HEAD'),
                    XTC_PLAYBOOK_DIRTY: process.env.XTC_PLAYBOOK_DIRTY ?? git(extensionDevelopmentPath, 'status', '--porcelain')
                } : explorerProbe ? { XTC_EXPLORER_PROBE_REPORT: runDirectory,
                    XTC_EXPLORER_PROBE_REFRESH: String(refreshDuringMove) } : { XTC_LSP_LOG_DIR: path.join(runDirectory, 'server-logs'), XTC_SETTINGS_PHASE: phase,
                    // the harness's test of reading a task's terminal reads it through the window's DevTools
                    ...harness ? { XTC_PLAYBOOK_UI_PORT: String(uiPort) } : {} },
            },
        });
    } catch (error) {
        await fs.writeFile(path.join(runDirectory, 'launcher-error.txt'), String(error) + '\n');
        throw error;
    } finally {
        await fs.cp(path.join(profile, 'logs'), path.join(runDirectory, 'logs'), { recursive: true }).catch(() => undefined);
        await fs.rm(profile, { recursive: true, force: true });
        await fs.writeFile(path.join(runDirectory, '.completed'), 'VS Code exited\n');
    }
}

function git(cwd: string, ...args: string[]): string {
    return execFileSync('git', args, { cwd, encoding: 'utf8' }).trim();
}

main().catch((err: unknown) => {
    console.error('[vscode-test] failed:', err);
    process.exit(1);
});
