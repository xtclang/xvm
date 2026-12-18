import * as fs from 'node:fs';
import * as path from 'node:path';
import * as vscode from 'vscode';

/** A log-retention setting's default and range, and the setting that it is at least, if any. */
interface LogLimit { default: number; minimum: number; maximum: number; atLeast?: string }

/**
 * The server's launch definition, lang/protocol's server-launch.json, which the build copies beside the server's jar:
 * the JVM options that the editors accept, the adaptive memory policy's, and the log-retention limits.
 */
export const serverLaunch: {
    adaptiveMemory: string[];
    jvmOptions: { sizes: string[]; collectors: string[]; maxProcessors: number };
    logRetention: Record<string, LogLimit>;
} = JSON.parse(fs.readFileSync(path.join(__dirname, '..', 'server', 'server-launch.json'), 'utf8'));

const escape = (text: string) => text.replace(/[.*+?^${}()|[\]\\]/g, '\\$&');
const collector = new RegExp(`^-XX:\\+Use(${serverLaunch.jvmOptions.collectors.join('|')})GC$`);

/** One argument per element; a bounded tuning surface cannot replace the launcher or LSP transport. */
export function validateJvmOptions(raw: unknown): string[] {
    if (!Array.isArray(raw) || raw.some(value => typeof value !== 'string')) throw new Error('JVM options must be an array of strings.');
    const memory = new RegExp(`^(${serverLaunch.jvmOptions.sizes.map(escape).join('|')})([1-9][0-9]*)([kKmMgG])$`);
    const sizes = new Map<string, bigint>();
    const keys = raw.map((option: string) => {
        const match = memory.exec(option);
        if (match) {
            const bytes = BigInt(match[2]) * ({ k: 1024n, m: 1048576n, g: 1073741824n }[match[3].toLowerCase()]!);
            if (bytes > 9223372036854775807n) throw new Error('JVM memory size is too large.');
            sizes.set(match[1], bytes);
            return match[1];
        }
        if (collector.test(option)) return 'collector';
        if (/^-XX:ActiveProcessorCount=[1-9][0-9]*$/.test(option) && Number(option.split('=')[1]) <= serverLaunch.jvmOptions.maxProcessors) return 'processors';
        throw new Error(`Unsupported JVM option: ${option}. Use heap/stack sizes, MaxMetaspaceSize, ReservedCodeCacheSize, ActiveProcessorCount or a supported collector.`);
    });
    if (new Set(keys).size !== keys.length) throw new Error('Duplicate or conflicting JVM options.');
    if (sizes.has('-Xms') && sizes.has('-Xmx') && sizes.get('-Xms')! > sizes.get('-Xmx')!) throw new Error('Initial heap must not exceed maximum heap.');
    return [...raw];
}

/** How the language server's JVM uses memory: xtc.server.memoryPolicy. */
export type MemoryPolicy = 'default' | 'adaptive';

/**
 * The adaptive policy's flags: ZGC, which starts with a small heap, keeps it near a 1 GB soft target, grows past it only
 * as far as the live data needs, and gives back memory unused for a minute; its maximum, three quarters of the machine's
 * memory, only guards the machine, as the JVM has none that adapts (ZGC's automatic heap sizing, JDK-8329758, is not in
 * a release).
 */
export const ADAPTIVE_JVM_OPTIONS = serverLaunch.adaptiveMemory;

/**
 * The memory flags of [policy], unless the options choose a collector or a maximum heap, which then win. The default
 * policy gives the maximum heap [maxHeap], as 4G, or none, the JVM's own: a quarter of the machine's memory, with its
 * default collector, which a chosen maximum keeps, since ZGC's uncompressed pointers make the same data take about half
 * as much heap again.
 */
export function memoryJvmOptions(options: readonly string[], policy: MemoryPolicy, maxHeap: string): string[] {
    if (options.some(option => collector.test(option) || option.startsWith('-Xmx'))) return [];
    if (policy === 'adaptive') return [...ADAPTIVE_JVM_OPTIONS];
    return maxHeap.trim() === '' ? [] : validateJvmOptions([`-Xmx${maxHeap.trim()}`]);
}

/** The memory policy and maximum heap, machine-local like the other runtime settings. */
export function runtimeMemoryOptions(options: readonly string[]): string[] {
    const settings = vscode.workspace.getConfiguration('xtc');
    const policy = settings.inspect<string>('server.memoryPolicy')?.globalValue === 'adaptive' ? 'adaptive' : 'default';
    return memoryJvmOptions(options, policy, settings.inspect<string>('server.maxHeap')?.globalValue ?? '');
}

export function runtimeJvmOptions(): string[] {
    // Ignore workspace JSON even if written manually: runtime tuning is machine-local.
    return validateJvmOptions(vscode.workspace.getConfiguration('xtc').inspect('java.vmOptions')?.globalValue ?? []);
}


export interface LogRetention { historyDays: number; maxFileMb: number; totalSizeMb: number; retainedSessions: number }
export const defaultRetention: Readonly<LogRetention> =
    Object.freeze(Object.fromEntries(Object.entries(serverLaunch.logRetention).map(([name, limit]) => [name, limit.default])) as unknown as LogRetention);
export function validateLogRetention(raw: unknown): LogRetention {
    if (raw === undefined) return { ...defaultRetention };
    if (!raw || typeof raw !== 'object' || Array.isArray(raw)) throw new Error('Log retention must be an object.');
    if (Object.keys(raw).some(key => !(key in defaultRetention))) throw new Error('Unknown log retention setting.');
    const value = { ...defaultRetention, ...raw };
    const values: Record<string, number> = value;
    const valid = Object.entries(serverLaunch.logRetention).every(([name, limit]) => Number.isInteger(values[name])
        && values[name] >= limit.minimum && values[name] <= limit.maximum && (limit.atLeast === undefined || values[name] >= values[limit.atLeast]));
    if (!valid) {
        const rule = Object.entries(serverLaunch.logRetention)
            .map(([name, limit]) => `${name} ${limit.minimum}–${limit.maximum}${limit.atLeast ? `, at least ${limit.atLeast}` : ''}`).join(', ');
        throw new Error(`Log retention: ${rule}.`);
    }
    return value;
}
export function runtimeLogOptions(): LogRetention {
    return validateLogRetention(vscode.workspace.getConfiguration('xtc').inspect('server.logs')?.globalValue);
}
export function runtimeLogArguments(): string[] {
    return Object.entries(runtimeLogOptions()).map(([key, value]) => `-Dxtc.logs.${key}=${value}`);
}
/** The server's own settings, which it takes as xtcServer in its initialization options. */
export interface ServerOptions { compileLibraries: boolean; replaceLibraries: boolean; folderXdk?: string }

/**
 * Whether the server compiles an opened XDK source's whole library, whether the workspace's own modules replace bundled
 * libraries of their names, and the XDK of the folders without a Gradle build, machine-local like the other runtime
 * settings.
 */
export function runtimeServerOptions(): ServerOptions {
    const settings = vscode.workspace.getConfiguration('xtc');
    const folderXdk = folderXdkOption(runtimeFolderXdk());
    return {
        compileLibraries: settings.inspect<boolean>('server.compileLibraries')?.globalValue !== false,
        replaceLibraries: settings.inspect<boolean>('server.replaceLibraries')?.globalValue !== false,
        ...(folderXdk === undefined ? {} : { folderXdk }),
    };
}

/** The user's xtc.server.folderXdk, as a settings file holds it, which need not be text. */
function runtimeFolderXdk(): unknown {
    return vscode.workspace.getConfiguration('xtc').inspect<unknown>('server.folderXdk')?.globalValue;
}

/**
 * The XDK of the folders without a Gradle build, xtc.server.folderXdk, as the server's folderXdk option takes it: none
 * while blank, and none for a value that is not text, which validateFolderXdk rejects before a restart.
 */
export function folderXdkOption(path: unknown): string | undefined {
    const named = typeof path === 'string' ? path.trim() : '';
    return named === '' ? undefined : named;
}

/** Rejects an xtc.server.folderXdk that is not text, which a settings file can hold, as the other runtime settings' checks do. */
export function validateFolderXdk(path: unknown = runtimeFolderXdk()): void {
    if (path !== undefined && path !== null && typeof path !== 'string') {
        throw new Error(`xtc.server.folderXdk must be the directory of an XDK, as text, not ${JSON.stringify(path)}.`);
    }
}
