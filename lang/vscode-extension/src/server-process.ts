import { spawn, type ChildProcess } from 'node:child_process';
import type { ChildProcessInfo } from 'vscode-languageclient/node';

/** How long a server that was told to end may take, as it first ends the programs that it runs. */
const END_LIMIT_MS = 10_000;

/**
 * The language server's process, which the extension ends itself. The language client would end a slow one with all the
 * processes below it, among them the Gradle daemon that the server started, which a terminal's build may be using.
 */
export class ServerProcess {
    private running: ChildProcess | undefined;

    /** Gets what the process that starts next prints to its standard error, from its start. */
    onError: (chunk: Buffer) => void = () => undefined;

    constructor(private readonly command: string, private readonly args: readonly string[], private readonly cwd: string,
                private readonly endLimitMs = END_LIMIT_MS, private readonly environment: NodeJS.ProcessEnv = {}) {}

    /** The process that was started last, also once it has ended. */
    get current(): ChildProcess | undefined {
        return this.running;
    }

    /** Starts the process, for the language client, which leaves its end to [end], as it does that of one before it. */
    start(): Promise<ChildProcessInfo> {
        this.end();
        const started = spawn(this.command, this.args, { cwd: this.cwd, env: { ...process.env, ...this.environment } });
        this.running = started;
        // that of this start, as the last of it may come once the next has begun
        const onError = this.onError;
        started.stderr.on('data', onError);
        return new Promise((resolve, reject) => {
            started.once('spawn', () => resolve({ process: started, detached: true }));
            started.once('error', reject);
        });
    }

    /** Kills the process [ending], the current one, and no other, unless it ends by itself within [limitMs]. */
    end(limitMs = this.endLimitMs, ending = this.running): void {
        if (!ending || ending.exitCode !== null || ending.signalCode !== null) return;
        const limit = setTimeout(() => ending.kill('SIGKILL'), limitMs);
        ending.once('exit', () => clearTimeout(limit));
    }
}
