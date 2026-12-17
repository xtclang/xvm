import * as vscode from 'vscode';

/** One argument per element; a bounded tuning surface cannot replace the launcher or LSP transport. */
export function validateJvmOptions(raw: unknown): string[] {
    if (!Array.isArray(raw) || raw.some(value => typeof value !== 'string')) throw new Error('JVM options must be an array of strings.');
    const memory = /^(-Xms|-Xmx|-Xss|-XX:MaxMetaspaceSize=|-XX:ReservedCodeCacheSize=)([1-9][0-9]*)([kKmMgG])$/;
    const sizes = new Map<string, bigint>();
    const keys = raw.map((option: string) => {
        const match = memory.exec(option);
        if (match) {
            const bytes = BigInt(match[2]) * ({ k: 1024n, m: 1048576n, g: 1073741824n }[match[3].toLowerCase()]!);
            if (bytes > 9223372036854775807n) throw new Error('JVM memory size is too large.');
            sizes.set(match[1], bytes);
            return match[1];
        }
        if (/^-XX:\+Use(G1|Serial|Parallel|Z)GC$/.test(option)) return 'collector';
        if (/^-XX:ActiveProcessorCount=[1-9][0-9]*$/.test(option) && Number(option.split('=')[1]) <= 1024) return 'processors';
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
export const ADAPTIVE_JVM_OPTIONS = ['-XX:+UseZGC', '-Xms64m', '-XX:SoftMaxHeapSize=1G', '-XX:MaxRAMPercentage=75', '-XX:ZUncommitDelay=60'];

/**
 * The memory flags of [policy], unless the options choose a collector or a maximum heap, which then win. The default
 * policy gives the maximum heap [maxHeap], as 4G, or none, the JVM's own: a quarter of the machine's memory, with its
 * default collector, which a chosen maximum keeps, since ZGC's uncompressed pointers make the same data take about half
 * as much heap again.
 */
export function memoryJvmOptions(options: readonly string[], policy: MemoryPolicy, maxHeap: string): string[] {
    if (options.some(option => /^-XX:\+Use(G1|Serial|Parallel|Z)GC$/.test(option) || option.startsWith('-Xmx'))) return [];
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
export const defaultRetention: Readonly<LogRetention> = Object.freeze({ historyDays: 7, maxFileMb: 10, totalSizeMb: 50, retainedSessions: 5 });
export function validateLogRetention(raw: unknown): LogRetention {
    if (raw === undefined) return { ...defaultRetention };
    if (!raw || typeof raw !== 'object' || Array.isArray(raw)) throw new Error('Log retention must be an object.');
    if (Object.keys(raw).some(key => !(key in defaultRetention))) throw new Error('Unknown log retention setting.');
    const value = { ...defaultRetention, ...raw };
    if (!Object.values(value).every(Number.isInteger) || value.historyDays < 1 || value.historyDays > 90 || value.maxFileMb < 1 || value.maxFileMb > 100 || value.totalSizeMb < value.maxFileMb || value.totalSizeMb > 1000 || value.retainedSessions < 1 || value.retainedSessions > 20) throw new Error('Log retention: days 1–90, file MB 1–100, archive MB at least file MB and at most 1000, retired sessions 1–20.');
    return value;
}
export function runtimeLogOptions(): LogRetention {
    return validateLogRetention(vscode.workspace.getConfiguration('xtc').inspect('server.logs')?.globalValue);
}
export function runtimeLogArguments(): string[] {
    return Object.entries(runtimeLogOptions()).map(([key, value]) => `-Dxtc.logs.${key}=${value}`);
}
/**
 * Whether the server compiles an opened XDK source's whole library, whether the workspace's own modules replace bundled
 * libraries of their names, and the XDK of the folders without a Gradle build, machine-local like the other runtime
 * settings.
 */
export function runtimeLibraryArguments(): string[] {
    const settings = vscode.workspace.getConfiguration('xtc');
    const compile = settings.inspect<boolean>('server.compileLibraries')?.globalValue;
    const replace = settings.inspect<boolean>('server.replaceLibraries')?.globalValue;
    return [`-Dxtc.lsp.compileLibraries=${compile !== false}`, `-Dxtc.lsp.replaceLibraries=${replace !== false}`,
        ...folderXdkArguments(runtimeFolderXdk())];
}

/** The user's xtc.server.folderXdk, as a settings file holds it, which need not be text. */
function runtimeFolderXdk(): unknown {
    return vscode.workspace.getConfiguration('xtc').inspect<unknown>('server.folderXdk')?.globalValue;
}

/**
 * The XDK of the folders without a Gradle build, xtc.server.folderXdk, as the server's xtc.lsp.folderXdk takes it: none
 * while blank, and none for a value that is not text, which validateFolderXdk rejects before a restart.
 */
export function folderXdkArguments(path: unknown): string[] {
    const named = typeof path === 'string' ? path.trim() : '';
    return named === '' ? [] : [`-Dxtc.lsp.folderXdk=${named}`];
}

/** Rejects an xtc.server.folderXdk that is not text, which a settings file can hold, as the other runtime settings' checks do. */
export function validateFolderXdk(path: unknown = runtimeFolderXdk()): void {
    if (path !== undefined && path !== null && typeof path !== 'string') {
        throw new Error(`xtc.server.folderXdk must be the directory of an XDK, as text, not ${JSON.stringify(path)}.`);
    }
}
