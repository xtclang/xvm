import * as vscode from 'vscode';
import { Happenings, type HappeningsSources, type Workbench } from '../uiWait';

/** VS Code's workbench as a test gives a record: none of its events fires but those that [given] holds, the test's. */
export function quietWorkbench(given: { window?: object; workspace?: object; languages?: object; tasks?: object } = {}): Workbench {
    const never: vscode.Event<unknown> = () => new vscode.Disposable(() => undefined);
    const quiet = (events: object = {}): object => new Proxy(events, {
        get: (target, name) => Reflect.get(target, name) ?? (name === 'tabGroups' ? quiet() : never),
    });
    return {
        window: quiet(given.window), workspace: quiet(given.workspace), languages: quiet(given.languages), tasks: quiet(given.tasks),
    } as unknown as Workbench;
}

/**
 * The sources of a record of what happened whose clock, terminal, client, starting server and workbench the test gives
 * it, which then hears only what the test feeds it: by default a workbench of which nothing fires ([quietWorkbench]). A
 * real event, such as the window's, noted at a test's clock that has stopped, would be under way for good.
 */
export function quietSources(sources: HappeningsSources = {}): HappeningsSources {
    return { terminal: async () => undefined, language: () => undefined, workbench: quietWorkbench(), ...sources };
}

/** A record of what happened that hears only what the test feeds it ([quietSources]). */
export function record(sources: HappeningsSources = {}): Happenings {
    return new Happenings(quietSources(sources));
}
