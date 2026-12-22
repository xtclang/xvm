// The language server's log level, xtc.server.logLevel: Ecstasy: Cycle Language Server Log Level (Ctrl+Alt+X, then V)
// moves it to the next level, Ecstasy: Select Language Server Log Level (Ctrl+Alt+X, then Shift+V) chooses one, and the
// settings hold it; each command says which level is in effect, and a running server takes the level at once, unless
// XTC_LOG_LEVEL keeps it at its own.

import * as assert from 'node:assert';
import * as vscode from 'vscode';
import { getClient } from '../../lsp-client';
import {
    cycleServerLogLevel, DEFAULT_LOG_LEVEL, LOG_LEVELS, LogLevel, logLevelMessage, logLevelOverride, LogLevelUi, nextLogLevel,
    selectServerLogLevel,
} from '../../log-level';
import { configurationProperties } from '../../settings-report';
import { waitFor } from '../wait';

const PUBLISHER_AND_NAME = 'xtclang.xtc-language';

/** A stand-in for the notification, with what it was asked to say. */
function recordingUi(): { ui: LogLevelUi; shown: string[] } {
    const shown: string[] = [];
    return { ui: { show: message => { shown.push(message); } }, shown };
}

/** The user's saved xtc.server.logLevel. */
function saved(): unknown {
    return vscode.workspace.getConfiguration('xtc').inspect('server.logLevel')?.globalValue;
}

suite('Server log level', function () {
    this.timeout(60_000);
    let before: unknown;

    suiteSetup(async () => {
        await vscode.extensions.getExtension(PUBLISHER_AND_NAME)?.activate();
        before = saved();
    });

    suiteTeardown(async () => {
        await vscode.workspace.getConfiguration('xtc').update('server.logLevel', before, vscode.ConfigurationTarget.Global);
    });

    test('the setting offers the levels, from the fewest lines to the most, machine-local, and the commands have their keys', () => {
        const packageJson = vscode.extensions.getExtension(PUBLISHER_AND_NAME)!.packageJSON;
        const setting: { enum?: string[]; default?: unknown; scope?: string } = configurationProperties(packageJson.contributes.configuration)['xtc.server.logLevel'];
        assert.deepStrictEqual(setting.enum, [...LOG_LEVELS]);
        assert.strictEqual(setting.default, DEFAULT_LOG_LEVEL);
        assert.strictEqual(setting.scope, 'machine');
        const keys = (packageJson.contributes.keybindings as { command: string; key: string }[])
            .filter(binding => binding.command.endsWith('ServerLogLevel'))
            .map(binding => `${binding.command} ${binding.key}`);
        assert.deepStrictEqual(keys, ['xtc.cycleServerLogLevel ctrl+alt+x v', 'xtc.selectServerLogLevel ctrl+alt+x shift+v']);
    });

    test('the cycle goes to the level that logs more, and from TRACE back to ERROR', () => {
        assert.deepStrictEqual(LOG_LEVELS.map(nextLogLevel), ['WARN', 'INFO', 'DEBUG', 'TRACE', 'ERROR']);
    });

    test('XTC_LOG_LEVEL overrides the setting, and the message names the level in effect', () => {
        assert.strictEqual(logLevelOverride({}), undefined);
        assert.strictEqual(logLevelOverride({ XTC_LOG_LEVEL: '  ' }), undefined);
        assert.deepStrictEqual(logLevelOverride({ XTC_LOG_LEVEL: ' trace ' }), { source: 'XTC_LOG_LEVEL', value: 'trace' });
        assert.strictEqual(logLevelMessage('DEBUG', undefined), 'Ecstasy server log level: DEBUG');
        const overridden = logLevelMessage('DEBUG', { source: 'XTC_LOG_LEVEL', value: 'TRACE' });
        assert.ok(overridden.startsWith('Ecstasy servers log at XTC_LOG_LEVEL=TRACE, which overrides the setting.'), overridden);
        assert.ok(overridden.includes('The setting is now DEBUG, which applies once XTC_LOG_LEVEL is unset.'), overridden);
    });

    test('each press saves the next level and says it; a choice saves that level, and an unknown one is refused', async () => {
        const settings = vscode.workspace.getConfiguration('xtc');
        await settings.update('server.logLevel', 'INFO', vscode.ConfigurationTarget.Global);
        const { ui, shown } = recordingUi();
        const levels: LogLevel[] = [];
        for (let press = 0; press < 4; press++) {
            levels.push(await cycleServerLogLevel(ui));
            assert.strictEqual(saved(), levels[levels.length - 1]);
        }
        assert.deepStrictEqual(levels, ['DEBUG', 'TRACE', 'ERROR', 'WARN']);
        assert.deepStrictEqual(shown, levels.map(level => logLevelMessage(level, logLevelOverride())));
        assert.strictEqual(await selectServerLogLevel('TRACE', ui), 'TRACE');
        assert.strictEqual(saved(), 'TRACE');
        assert.strictEqual(shown[shown.length - 1], logLevelMessage('TRACE', logLevelOverride()));
        await assert.rejects(async () => selectServerLogLevel('OFF', ui), /OFF/);
        await assert.rejects(async () => vscode.commands.executeCommand('xtc.selectServerLogLevel', 'LOUD'), /LOUD/);
        assert.strictEqual(saved(), 'TRACE');
        // a setting that is not a level, as a settings file can hold, cycles from the default
        await settings.update('server.logLevel', 'LOUD', vscode.ConfigurationTarget.Global);
        assert.strictEqual(await cycleServerLogLevel(ui), nextLogLevel(DEFAULT_LOG_LEVEL));
    });

    test('a running server takes the saved level at once, unless XTC_LOG_LEVEL keeps it at its own', async () => {
        const client = await waitFor(async () => getClient(), value => value?.isRunning() ?? false, 'The language server runs');
        type Status = { logLevel: { level: string; override?: string | null } };
        const status = () => client!.sendRequest<Status>('xtc/languageServiceStatus');
        const override = logLevelOverride();
        const started = (await status()).logLevel;
        assert.strictEqual(started.override ?? null, override ? `${override.source}=${override.value}` : null);
        for (const level of ['DEBUG', 'ERROR'] as const) {
            await vscode.commands.executeCommand('xtc.selectServerLogLevel', level);
            if (override === undefined) {
                await waitFor(status, value => value.logLevel.level === level, `The server logs at ${level}`);
            } else {
                // the setting is saved, and the server stays at the override's level
                assert.strictEqual(saved(), level);
                assert.strictEqual((await status()).logLevel.level, started.level);
            }
        }
    });
});
