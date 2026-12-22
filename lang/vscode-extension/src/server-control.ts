import * as fs from 'node:fs/promises';
import * as http from 'node:http';
import * as os from 'node:os';
import * as path from 'node:path';
import { randomUUID, timingSafeEqual } from 'node:crypto';

/** The environment variable that moves the discovery files, which `xtc-lsp` reads too. */
export const DIRECTORY_VARIABLE = 'XTC_EDITOR_CONTROL_DIR';

/** The largest discovery file that `removeExited` reads, as `xtc-lsp` reads none larger. */
const RECORD_LIMIT = 65536;

/**
 * The directory of the discovery files: `XTC_EDITOR_CONTROL_DIR`'s where that is an absolute path, and else
 * `~/.xtc/editor-control`, on every platform. A value that is set but is not an absolute path goes to `ignored`.
 */
export function controlDirectory(environment: NodeJS.ProcessEnv = process.env, home: string = os.homedir(),
    ignored: (value: string) => void = () => {}): string {
    const value = environment[DIRECTORY_VARIABLE]?.trim() ? environment[DIRECTORY_VARIABLE] : undefined;
    if (value !== undefined && path.isAbsolute(value)) return value;
    if (value !== undefined) ignored(value);
    return path.join(home, '.xtc', 'editor-control');
}

/**
 * Deletes the discovery files in `directory` of editors whose process is not running, as one that crashed or was
 * killed, or a test's, leaves, and returns the number deleted. A file that is not a discovery file, or that cannot be
 * read whole, as one that its editor is still writing, is kept, and so is a link.
 */
export async function removeExited(directory: string, running: (pid: number) => boolean = isRunning): Promise<number> {
    let removed = 0;
    for (const name of (await fs.readdir(directory)).filter(name => name.endsWith('.json'))) {
        const file = path.join(directory, name);
        try {
            const info = await fs.lstat(file);
            if (!info.isFile() || info.size > RECORD_LIMIT) continue;
            const record = JSON.parse(await fs.readFile(file, 'utf8'));
            if (record?.version !== 1 || !Number.isSafeInteger(record.pid) || record.pid <= 0 || running(record.pid)) continue;
            await fs.rm(file, { force: true });
            removed++;
        } catch {
            // one that its editor is still writing, or that another editor removed first
        }
    }
    return removed;
}

/** Whether the process `pid` is running: signal 0 only asks, and a process of another user's answers EPERM. */
function isRunning(pid: number): boolean {
    try {
        process.kill(pid, 0);
        return true;
    } catch (error) {
        return (error as NodeJS.ErrnoException).code === 'EPERM';
    }
}

/**
 * Editor-owned CLI endpoint: survives server crashes and delegates restart to the existing client lifecycle. It removes
 * its discovery file when it closes and, as it starts, those of editors that have exited (`removeExited`).
 */
export class ServerControlEndpoint {
    private readonly id = randomUUID();
    private readonly token = randomUUID() + randomUUID();
    private readonly server: http.Server;
    private readonly descriptor: string;
    private busy = false;
    private closed = false;

    private constructor(directory: string, private readonly projects: () => string[], private readonly restart: () => Promise<void>) {
        this.descriptor = path.join(directory, `${this.id}.json`);
        this.server = http.createServer((request, response) => {
            void this.handle(request, response).catch(() => response.destroy());
        });
        this.server.requestTimeout = 5000;
        this.server.headersTimeout = 5000;
    }

    static async start(directory: string, projects: () => string[], restart: () => Promise<void>): Promise<ServerControlEndpoint> {
        await fs.mkdir(directory, { recursive: true, mode: 0o700 });
        if ((await fs.lstat(directory)).isSymbolicLink()) throw new Error('Control directory must not be a symbolic link');
        if (process.platform !== 'win32') await fs.chmod(directory, 0o700);
        await removeExited(directory).catch(() => 0);
        const control = new ServerControlEndpoint(directory, projects, restart);
        try {
            await new Promise<void>((resolve, reject) => {
                control.server.once('error', reject);
                control.server.listen(0, '127.0.0.1', resolve);
            });
            const address = control.server.address();
            if (!address || typeof address === 'string') throw new Error('Control server has no TCP port');
            await fs.writeFile(control.descriptor, JSON.stringify({ ...control.status(), port: address.port, token: control.token }),
                { flag: 'wx', mode: 0o600 });
            return control;
        } catch (error) {
            await control.close();
            throw error;
        }
    }

    private status(): object {
        return { version: 1, id: this.id, ide: 'vscode', pid: process.pid, projects: this.projects() };
    }

    private async handle(request: http.IncomingMessage, response: http.ServerResponse): Promise<void> {
        const actual = Buffer.from(request.headers.authorization ?? '');
        const expected = Buffer.from(`Bearer ${this.token}`);
        const reply = (code: number, value: object) => {
            response.writeHead(code, { 'Content-Type': 'application/json' });
            response.end(JSON.stringify(value));
        };
        if (request.headers.origin !== undefined || actual.length !== expected.length || !timingSafeEqual(actual, expected)) {
            reply(403, { error: 'Unauthorized' });
            return;
        }
        if (request.method === 'GET' && request.url === '/status') {
            reply(200, this.status());
        } else if (request.method === 'POST' && request.url === '/restart') {
            if (this.busy) { reply(409, { error: 'Restart already in progress' }); return; }
            this.busy = true;
            try {
                if (this.closed) throw new Error('Workspace is closing');
                await this.restart();
                reply(200, { ...this.status(), message: 'Server restarted; the editor is resynchronizing open buffers.' });
            } catch (error) {
                reply(500, { error: error instanceof Error ? error.message : String(error) });
            } finally { this.busy = false; }
        } else {
            reply(404, { error: 'Unknown operation' });
        }
    }

    async close(): Promise<void> {
        if (this.closed) return;
        this.closed = true;
        this.server.closeAllConnections();
        await new Promise<void>(resolve => this.server.close(() => resolve()));
        await fs.rm(this.descriptor, { force: true });
    }
}
