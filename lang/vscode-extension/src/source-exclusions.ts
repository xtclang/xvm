import * as vscode from 'vscode';

/**
 * The globs that the language server's discovery of the workspace's modules leaves out, beside its own rules: the
 * user's `xtc.compiler.exclude`, and the patterns of VS Code's `files.exclude` that are on, of the window and of each
 * workspace folder, once each. The server matches each against the paths relative to every workspace folder, so a
 * folder's own `files.exclude` applies to the others too.
 */
export function excludeGlobs(): string[] {
    const scopes: (vscode.Uri | undefined)[] = [undefined, ...(vscode.workspace.workspaceFolders ?? []).map(folder => folder.uri)];
    return [...new Set(scopes.flatMap(scope => [
        ...strings(vscode.workspace.getConfiguration('xtc.compiler', scope).get<unknown>('exclude', [])),
        ...enabledPatterns(vscode.workspace.getConfiguration('files', scope).get<unknown>('exclude', {})),
    ]))];
}

/**
 * The patterns of a `files.exclude` value that are on: those whose value is `true`. One that is `false`, or a `when`
 * clause, which depends on a sibling file's name, is not.
 */
export function enabledPatterns(patterns: unknown): string[] {
    if (patterns === null || typeof patterns !== 'object' || Array.isArray(patterns)) return [];
    return Object.entries(patterns).filter(([, on]) => on === true).map(([pattern]) => pattern);
}

/** The strings of a setting that should hold an array of them; none for another value, which the settings editor flags. */
function strings(value: unknown): string[] {
    return Array.isArray(value) ? value.filter((item): item is string => typeof item === 'string') : [];
}
