import * as fs from 'node:fs';
import * as path from 'node:path';
import * as vscode from 'vscode';
import type { LanguageClient } from 'vscode-languageclient/node';

import { buildMode, createEmbeddedBuildTask, embeddedRunTerminal, folderExecution, taskFolder, type BuildMode, type TaskOwner } from './embedded-execution';
import { gradleProjects, gradleTasks } from './gradle-projects';
import { buildTasks, gradleBuild, gradleRoot, runRoot, within, type GradleBuild } from './gradle-root';
import { gradleArguments, gradleTerminal } from './gradle-run';

export interface XtcTaskDefinition extends vscode.TaskDefinition {
    moduleName: string;
    methodName?: string;
    /** Comma-separated arguments; prefer [args], which is passed exactly as given. */
    moduleArguments?: string;
    args?: string[];
    /** A source URI identifying the module for embedded runs; the module name is used otherwise. */
    moduleUri?: string;
    mode?: BuildMode;
    /** Legacy switch: true runs with Gradle, false with the `xtc` command line. Absent follows [mode]. */
    useGradle?: boolean;
    quietMode?: boolean;
    /** The task's folder, a URI, in a window of several ([taskFolder]). */
    folder?: string;
}

type ClientAccess = () => LanguageClient | undefined;

export class XtcTaskProvider implements vscode.TaskProvider {
    static readonly type = 'xtc';

    constructor(private readonly client: ClientAccess) {}

    provideTasks(): vscode.ProviderResult<vscode.Task[]> {
        return (vscode.workspace.workspaceFolders ?? []).flatMap(folder => this.folderTasks(folder));
    }

    /**
     * The tasks of [folder]: its embedded Build and Rebuild in embedded mode; for a folder with a Gradle build, whose tasks
     * run where [build] says, its Gradle Build in Gradle mode, and its Test and Clean in either, as embedded mode has none.
     */
    folderTasks(folder: vscode.WorkspaceFolder,
        build = fs.existsSync(path.join(folder.uri.fsPath, 'build.gradle.kts')) ? gradleBuild(folder) : undefined): vscode.Task[] {
        const tasks: vscode.Task[] = [];
        if (buildMode(folder) === 'embedded') {
            tasks.push(
                createEmbeddedBuildTask(this.client, folder, false),
                createEmbeddedBuildTask(this.client, folder, true)
            );
        } else if (build) {
            tasks.push(gradleBuildTask(this.client, folder, false, build));
        }
        if (build) {
            tasks.push(
                lifecycleTask(this.client, 'test', folder, () => build),
                lifecycleTask(this.client, 'clean', folder, () => build)
            );
        }
        return tasks;
    }

    resolveTask(task: vscode.Task): vscode.ProviderResult<vscode.Task> {
        const definition = task.definition as XtcTaskDefinition;
        // a task of tasks.json belongs to its folder, whose build mode it takes, or to the one that it names
        const scope = folderNamed(definition) ?? (typeof task.scope === 'object' ? task.scope : undefined);
        if (!definition.moduleName) return undefined;
        const owner = () => savedTaskFolder(definition, scope);
        if (!definition.moduleName.startsWith('_')) return createXtcRunTask(definition, this.client, scope, owner);
        // a Build, Test or Clean that was saved while the window had one folder: VS Code finds no such task any more
        const [, kind, name] = /^_(embedded|lifecycle)_(\w+)$/.exec(definition.moduleName) ?? [];
        if (!scope) return undefined;
        if (kind === 'embedded' && (name === 'build' || name === 'rebuild')) {
            const saved = createEmbeddedBuildTask(this.client, scope, name === 'rebuild', undefined, owner);
            saved.definition = definition;
            return saved;
        }
        return kind === 'lifecycle' && name in LIFECYCLE
            ? lifecycleTask(this.client, name as Lifecycle, scope, () => gradleBuild(scope), definition, owner)
            : undefined;
    }
}

/**
 * The folder that the saved task with [definition] that now runs is of. VS Code runs one task for all with the same
 * definition and does not say which, so where the tasks.json of several [folders] has it ([saved]) the user is asked, by
 * [pick], unless it names its folder; [scope], the folder that it was made for, where none has it. Null when they pick none.
 */
export async function savedTaskFolder(definition: XtcTaskDefinition, scope: vscode.WorkspaceFolder | undefined,
    folders: readonly vscode.WorkspaceFolder[] = vscode.workspace.workspaceFolders ?? [], saved = savedTasks, pick = pickTaskFolder):
    Promise<vscode.WorkspaceFolder | undefined | null> {
    const named = folderNamed(definition, folders);
    if (named || folders.length < 2) return named ?? scope;
    const key = definitionKey(definition);
    const owners = folders.filter(folder => saved(folder).some(task => definitionKey(task) === key));
    return owners.length < 2 ? owners[0] ?? scope : await pick(owners) ?? null;
}

/** The tasks of this extension in [folder]'s tasks.json. */
function savedTasks(folder: vscode.WorkspaceFolder): XtcTaskDefinition[] {
    const tasks = vscode.workspace.getConfiguration('tasks', folder).inspect<XtcTaskDefinition[]>('tasks')?.workspaceFolderValue;
    return Array.isArray(tasks) ? tasks.filter(task => task?.type === XtcTaskProvider.type) : [];
}

async function pickTaskFolder(folders: readonly vscode.WorkspaceFolder[]): Promise<vscode.WorkspaceFolder | undefined> {
    const picked = await vscode.window.showQuickPick(folders.map(folder => ({ label: folder.name, folder })),
        { placeHolder: 'Several folders have this task. To run it without this question, give it a "folder" in tasks.json' });
    return picked?.folder;
}

/** What tells a definition from others, without what else tasks.json says of its task, such as its label. */
function definitionKey({ moduleName, methodName, moduleArguments, args, moduleUri, mode, useGradle, quietMode, folder }: XtcTaskDefinition): string {
    return JSON.stringify({ moduleName, methodName, moduleArguments, args, moduleUri, mode, useGradle, quietMode, folder });
}

/** The folder of the window's [folders] that [definition] names. */
function folderNamed(definition: XtcTaskDefinition,
    folders: readonly vscode.WorkspaceFolder[] = vscode.workspace.workspaceFolders ?? []): vscode.WorkspaceFolder | undefined {
    return folders.find(folder => folder.uri.toString() === definition.folder);
}

/** The tasks of a folder's Gradle build: their names, their groups, and what Gradle runs for them. */
const LIFECYCLE = {
    build: { name: 'Build', group: vscode.TaskGroup.Build, tasks: (build: GradleBuild) => buildTasks(build, ['build']) },
    rebuild: { name: 'Rebuild', group: vscode.TaskGroup.Build, tasks: (build: GradleBuild) => buildTasks(build, ['clean', 'build']) },
    test: { name: 'Test', group: vscode.TaskGroup.Test, tasks: () => gradleTasks('testXtc') },
    clean: { name: 'Clean', group: vscode.TaskGroup.Clean, tasks: (build: GradleBuild) => buildTasks(build, ['clean']) },
};
type Lifecycle = keyof typeof LIFECYCLE;

/**
 * [folder]'s Gradle Build, or with [rebuild] its Rebuild, which Ecstasy: Build and Rebuild run in Gradle mode, as the
 * folder's own Build task is: its build's `build`, after `clean` for Rebuild, of an included build's projects
 * ([buildTasks]), where [build] says its tasks run.
 */
export function gradleBuildTask(client: ClientAccess, folder: vscode.WorkspaceFolder, rebuild: boolean,
    build: GradleBuild = gradleBuild(folder)): vscode.Task {
    return lifecycleTask(client, rebuild ? 'rebuild' : 'build', folder, () => build);
}

/**
 * The task [kind] of [folder]'s Gradle build, [build], where that says its tasks run; for a saved one, with its own
 * [definition], of the folder that [owner] answers once it runs.
 */
function lifecycleTask(client: ClientAccess, kind: Lifecycle, folder: vscode.WorkspaceFolder, build: () => GradleBuild,
    definition: XtcTaskDefinition = { type: XtcTaskProvider.type, moduleName: `_lifecycle_${kind}`, mode: 'gradle', ...taskFolder(folder) },
    owner: TaskOwner = async () => folder): vscode.Task {
    const { name, group, tasks } = LIFECYCLE[kind];
    const task = new vscode.Task(
        definition,
        folder,
        name,
        'xtc',
        folderExecution(client, 'build', name, owner, own => {
            const ran = own && own !== folder ? gradleBuild(own) : build();
            return gradleTerminal(client, 'build', name, ran.root, tasks(ran));
        }),
        group === vscode.TaskGroup.Clean ? [] : ['$xtc']
    );
    task.group = group;
    task.presentationOptions = { reveal: vscode.TaskRevealKind.Always, panel: vscode.TaskPanelKind.Shared };
    return task;
}

/**
 * The folder that a run of the module at [moduleUri] takes its build mode from: the folder that holds the module, or
 * else [scope], the folder that the run's task belongs to, or else the only folder open. None in a window of several
 * folders, where [buildMode] takes Gradle as soon as one of them builds and runs with it, rather than the first folder's
 * mode.
 */
export function runFolder(moduleUri: string | undefined, scope?: vscode.WorkspaceFolder): vscode.WorkspaceFolder | undefined {
    const owner = moduleUri ? vscode.workspace.getWorkspaceFolder(vscode.Uri.parse(moduleUri)) : undefined;
    const folders = vscode.workspace.workspaceFolders ?? [];
    return owner ?? scope ?? (folders.length === 1 ? folders[0] : undefined);
}

/** How a run definition executes: an explicit mode, the legacy switch, or the build mode of its folder ([runFolder]). */
function runMode(definition: XtcTaskDefinition, scope?: vscode.WorkspaceFolder): BuildMode | 'cli' {
    if (definition.mode) {
        return definition.mode;
    }
    if (definition.useGradle !== undefined) {
        return definition.useGradle ? 'gradle' : 'cli';
    }
    return buildMode(runFolder(definition.moduleUri, scope));
}

/**
 * The folder whose build runs Ecstasy: Run Module's module, of the source [source], or of none, as for a module name
 * typed in: the folder of [folders], the window's, that holds the source, or the window's only one. In a window of
 * several, for a source that none of them holds, or none, the one that [pick], VS Code's folder picker, answers, as the
 * module's name does not tell which folder's build has it: the server names a module's project by its path in its build
 * tree, which two builds' root projects share as `:`. Undefined when the pick is canceled; no folder in a window without.
 */
export async function moduleRunFolder(source: string | undefined, folders: readonly vscode.WorkspaceFolder[] = vscode.workspace.workspaceFolders ?? [],
    pick: () => Thenable<vscode.WorkspaceFolder | undefined> = () => vscode.window.showWorkspaceFolderPick({ placeHolder: 'The folder whose build runs the module' })):
    Promise<{ folder?: vscode.WorkspaceFolder } | undefined> {
    const file = source === undefined ? undefined : vscode.Uri.parse(source);
    // the innermost of them, as VS Code takes a file's folder
    const owner = file && folders.filter(folder => folder.uri.scheme === file.scheme && within(file.fsPath, folder.uri.fsPath))
        .sort((one, other) => other.uri.fsPath.length - one.uri.fsPath.length)[0];
    if (owner || folders.length < 2) return { folder: owner ?? folders[0] };
    const picked = await pick();
    return picked && { folder: picked };
}

/**
 * Ecstasy: Run Module's task, from a Run lens, an editor or the command: the module [moduleName] of the source [source],
 * in [mode]. An embedded run takes the source itself; every run takes [folder], by default the folder of the source
 * ([runFolder]), as its task's, where it runs, as a module's name alone does not tell it in a window of several folders.
 */
export function runModuleTask(client: ClientAccess, source: string | undefined, moduleName: string, mode: BuildMode,
    folder: vscode.WorkspaceFolder | undefined = runFolder(source)): vscode.Task {
    const definition: XtcTaskDefinition = {
        type: XtcTaskProvider.type,
        moduleName,
        moduleUri: mode === 'embedded' ? source : undefined,
        mode,
        quietMode: true,
        ...(mode === 'gradle' ? taskFolder(folder) : {}),
    };
    return createXtcRunTask(definition, client, folder);
}

/**
 * The task that runs [definition]'s module, in the build mode of its folder, or of [scope], the folder its task is of. For
 * a saved one that names no source in the window, [owner] answers its folder once it runs.
 */
export function createXtcRunTask(definition: XtcTaskDefinition, client: ClientAccess, scope?: vscode.WorkspaceFolder,
    owner: TaskOwner = async () => scope): vscode.Task {
    const { moduleName, moduleUri } = definition;
    const mode = runMode(definition, scope);
    // the mode too is that of the folder that it runs in, which another folder's task with this definition need not share
    const terminal = (own: vscode.WorkspaceFolder | undefined, resolved: vscode.TaskDefinition) => {
        const run = resolved as XtcTaskDefinition;
        const folder = runFolder(run.moduleUri, own);
        return runMode(run, own) === 'gradle'
            ? gradleTerminal(client, 'run', run.moduleName, runRoot(folder), gradleRunArguments(run))
            : embeddedRunTerminal(client, {
                module: run.moduleUri ?? run.moduleName,
                // a saved task keeps its root URI after the file is renamed or moved; the name still finds the module
                moduleName: run.moduleName,
                label: run.moduleName,
                method: run.methodName,
                args: moduleArguments(run),
                folder,
            });
    };
    const execution = () => {
        if (mode !== 'cli') {
            const inWindow = moduleUri && vscode.workspace.getWorkspaceFolder(vscode.Uri.parse(moduleUri));
            return folderExecution(client, 'run', moduleName, inWindow ? async () => scope : owner, terminal);
        }
        const { command, args } = directRunCommand(definition);
        // where the module's folder's Gradle build is: a task of the window's runs where VS Code's terminal starts, which in
        // a window of several folders need not be that folder
        const folder = runFolder(moduleUri, scope);
        return new vscode.ShellExecution(command, args, folder ? { cwd: gradleRoot(folder) } : undefined);
    };

    const task = new vscode.Task(definition, vscode.TaskScope.Workspace, `Run ${moduleName}`, 'xtc', execution(), []);
    const embedded = mode === 'embedded';
    task.presentationOptions = {
        reveal: vscode.TaskRevealKind.Always, panel: embedded ? vscode.TaskPanelKind.Dedicated : vscode.TaskPanelKind.Shared, clear: embedded,
    };
    return task;
}

/** The arguments a run passes to the module's entry method: the definition's args, or else its moduleArguments. */
function moduleArguments(definition: XtcTaskDefinition): string[] {
    return definition.args ?? splitModuleArguments(definition.moduleArguments);
}

/** Gradle's arguments that run the definition's module with runXtc, in the module's Gradle project from [projects]. */
export function gradleRunArguments(definition: XtcTaskDefinition, projects = gradleProjects()): string[] {
    const run = { module: definition.moduleName, method: definition.methodName, args: moduleArguments(definition) };
    return [...(definition.quietMode ?? true ? ['-q'] : []), ...gradleArguments(run, projects)];
}

/** The xtc command and its arguments that run the definition's module, with the module's arguments as they are. */
export function directRunCommand(definition: XtcTaskDefinition): { command: string; args: string[] } {
    return {
        command: 'xtc',
        args: ['run', ...(definition.moduleName ? [definition.moduleName] : []), ...moduleArguments(definition)],
    };
}

function splitModuleArguments(moduleArguments?: string): string[] {
    if (!moduleArguments) {
        return [];
    }

    return moduleArguments
        .split(',')
        .map(arg => arg.trim())
        .filter(Boolean);
}
