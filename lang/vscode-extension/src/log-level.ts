import * as vscode from 'vscode';

/**
 * The levels of the language server's own loggers, xtc.server.logLevel's, from the one that logs the least to the one
 * that logs the most, by logback's names, as lang/protocol's ServerLogLevel has them. OFF is not one of them: it would
 * also silence the server's warnings and errors, which the output channel shows.
 */
export const LOG_LEVELS = ['ERROR', 'WARN', 'INFO', 'DEBUG', 'TRACE'] as const;
export type LogLevel = typeof LOG_LEVELS[number];
export const DEFAULT_LOG_LEVEL: LogLevel = 'INFO';

/** The environment variable that keeps a server at its level whatever the setting says; the server inherits it from the extension host. */
export const LOG_LEVEL_VARIABLE = 'XTC_LOG_LEVEL';

/** What keeps the server at its level, with the value it is set to. */
export interface LogLevelOverride { source: string; value: string }

/** How long the notification that names the level shows, unless the next one replaces it. */
const SHOWN_MS = 3000;

export function isLogLevel(value: unknown): value is LogLevel {
    return typeof value === 'string' && (LOG_LEVELS as readonly string[]).includes(value);
}

/** The level after [level], which logs more, and after TRACE, which logs the most, ERROR: what each press of the cycle chooses. */
export function nextLogLevel(level: LogLevel): LogLevel {
    return LOG_LEVELS[(LOG_LEVELS.indexOf(level) + 1) % LOG_LEVELS.length];
}

/**
 * The user's xtc.server.logLevel as the settings hold it, or the default, from the user settings only, as the other
 * xtc.server settings: what the server's workspace/configuration request for it is answered with, which the server checks.
 */
export function logLevelSetting(): unknown {
    return vscode.workspace.getConfiguration('xtc').inspect<unknown>('server.logLevel')?.globalValue ?? DEFAULT_LOG_LEVEL;
}

/** The saved level, or the default for a setting that is not a level. */
export function savedLogLevel(): LogLevel {
    const setting = logLevelSetting();
    return isLogLevel(setting) ? setting : DEFAULT_LOG_LEVEL;
}

/** The override of [environment], the extension host's, which the server inherits: XTC_LOG_LEVEL where it is set; none otherwise. */
export function logLevelOverride(environment: NodeJS.ProcessEnv = process.env): LogLevelOverride | undefined {
    const value = environment[LOG_LEVEL_VARIABLE]?.trim();
    return value ? { source: LOG_LEVEL_VARIABLE, value } : undefined;
}

/** What the notification says of the saved [level]: the level in effect, which [override] sets where it is set. */
export function logLevelMessage(level: LogLevel, override: LogLevelOverride | undefined): string {
    return override === undefined
        ? `Ecstasy server log level: ${level}`
        : `Ecstasy servers log at ${override.source}=${override.value}, which overrides the setting. The setting is now ${level}, `
            + `which applies once ${override.source} is unset.`;
}

/** Where the commands say which level is in effect: a notification in the editor, and a recorder in the tests. */
export interface LogLevelUi { show(message: string): void }

/** The notification that names the level now, which the next one closes, so that each press shows one. */
let shownLevel: (() => void) | undefined;

/**
 * Says which level is in effect in a notification that closes itself after a few seconds, or once the next one shows:
 * a progress notification, which an information message cannot do, as nothing closes it.
 */
export function notificationUi(): LogLevelUi {
    return {
        show: message => {
            shownLevel?.();
            void vscode.window.withProgress({ location: vscode.ProgressLocation.Notification, title: message }, () => new Promise<void>(resolve => {
                // called by the timer, or by the next notification, each after the timer is set
                const close = () => {
                    clearTimeout(timer);
                    if (shownLevel === close) shownLevel = undefined;
                    resolve();
                };
                const timer = setTimeout(close, SHOWN_MS);
                shownLevel = close;
            }));
        },
    };
}

/** Saves [level], which the configuration listener tells a running server of, and says which level is in effect. */
async function select(level: LogLevel, ui: LogLevelUi): Promise<LogLevel> {
    if (level !== logLevelSetting()) {
        await vscode.workspace.getConfiguration('xtc').update('server.logLevel', level, vscode.ConfigurationTarget.Global);
    }
    ui.show(logLevelMessage(level, logLevelOverride()));
    return level;
}

/** Ecstasy: Cycle Language Server Log Level: the next level, which logs more, and after TRACE, ERROR again. */
export function cycleServerLogLevel(ui: LogLevelUi = notificationUi()): Promise<LogLevel> {
    return select(nextLogLevel(savedLogLevel()), ui);
}

/**
 * Ecstasy: Select Language Server Log Level: a level from a quick pick, with the saved one marked; [requested] skips the
 * picker, for keybindings and tests. Nothing is chosen when the picker is closed.
 */
export async function selectServerLogLevel(requested?: unknown, ui: LogLevelUi = notificationUi()): Promise<LogLevel | undefined> {
    if (requested !== undefined && !isLogLevel(requested)) throw new Error(`Unknown Ecstasy server log level: ${String(requested)}`);
    const saved = savedLogLevel();
    const selected = requested ?? (await vscode.window.showQuickPick(LOG_LEVELS.map(level => ({
        level, label: level, description: level === saved ? 'Selected' : undefined,
    })), {
        title: 'Ecstasy: Select Language Server Log Level',
        placeHolder: 'The level of the language server\'s own lines in server.log, from the fewest to the most',
    }))?.level;
    return selected === undefined ? undefined : select(selected, ui);
}
