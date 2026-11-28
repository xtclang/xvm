import * as fs from 'node:fs/promises';
import * as path from 'node:path';
import * as vscode from 'vscode';
import { getClient } from '../../lsp-client';
import type { Happenings } from '../uiWait';
import { QUIET_MS } from '../wait';

/**
 * The server's requests that a client repeats in the background, and the work that they make, as a workspace pull's
 * re-reading of the modules' names every 2 s does: such work counts as under way while its request is open, as a pull
 * that waits for an analysis is, but not as something that happened, which would keep every wait from going quiet.
 */
const BACKGROUND = new Set(['workspace/diagnostic', '$/cancelRequest', '$/setTrace', '$/progress']);

/** How many of the server's spans are kept, to find the request each piece of work is for: the newest. */
const SPANS = 200_000;

/** One piece of work under way, since [since], in milliseconds since the epoch, of the server process [pid], if any. */
interface Work {
    what: string;
    since: number;
    pid?: number;
}

/** A trace entry of the server, as far as the tour reads it. */
interface TraceEntry {
    sequence?: number;
    time?: string;
    id?: number;
    parent?: number;
    kind?: string;
    operation?: string;
    event?: string;
    direction?: string;
}

/** What a change of a file on disk leaves: the file, written or made, or no file, deleted. */
export type FileChange = 'written' | 'deleted';

/**
 * Files that the tour changes on disk, whose watcher events the server is to receive, as [Activity.expectFiles] watches
 * for them: those the tour's watcher has yet to see, by their paths, and the request that marks the language client's
 * connection once it has seen them all.
 */
interface ExpectedFiles {
    pending: Map<string, FileChange>;
    marker?: { answered: boolean; server: boolean };
}

/**
 * What could still make a wait's condition true, read as it is, not from a time: the requests the server is working on
 * and its compiles, from the traces it writes as it works, and when the last of them happened; and the playbook's
 * record of what else happens ([Happenings]), which the tour shares: VS Code's requests to the debug adapter that have
 * no response yet, of the step that made them, and when anything last happened, an edit, the diagnostics, a debug
 * event, a task's start or end, its terminal's output or its process's computing, or an embedded build's or run's
 * output, whose effect may still be drawing. A debug session, a task, an embedded build or run counts only by what it
 * shows: one whose program only waits for input, a Gradle task that hangs, or one whose stop did not take, is no work,
 * so a wait on it fails once nothing has happened for [QUIET_MS]; a launch or an attach, which waits for its program,
 * counts only by what that shows. A wait that only the window can satisfy, such as a widget that takes the keyboard,
 * counts none of the server's work ([inProgress]).
 */
export class Activity implements vscode.Disposable {
    /** The server's requests that started and have not ended, by their servers' process IDs and their trace IDs. */
    private readonly requests = new Map<string, Work>();
    /** How many of the server's requests have ended, by their methods. */
    private readonly ends = new Map<string, number>();
    /** The compiler's jobs and compiles under way, by their servers' process IDs and their trace IDs. */
    private readonly compiles = new Map<string, Work>();
    /**
     * How far each of the server's trace files has been read, by the file's device and inode: the server rotates its
     * trace at 10 MB, renaming the file it wrote, which keeps its inode, and writing a new one by the old name.
     */
    private readonly offsets = new Map<string, number>();
    /** The server's spans, requests, queries, jobs and compiles, by their keys: what each is, and what it is for. */
    private readonly spans = new Map<string, { operation: string; parent?: string }>();
    /** What of the server's work last happened, and when, which a wait that only the window can satisfy leaves out. */
    private serverLast: Work | undefined;
    /** The files changed on disk whose events the server is to receive, as [expectFiles] watches for them. */
    private readonly expected: ExpectedFiles[] = [];
    /** The newest xtc/healthCheck request the server's traces have, by its server's process ID and its sequence there. */
    private healthCheck: { pid: number; sequence: number; time: number } | undefined;
    /** The sequence of the latest workspace/didChangeWatchedFiles that each server received, by its process ID. */
    private readonly watchedFiles = new Map<number, number>();
    /** The read of the traces under way, which the next one follows: two at once would take the same lines twice. */
    private reading: Promise<void> = Promise.resolve();
    private readonly subscriptions: vscode.Disposable[];

    /**
     * [record] is what else happens, which the activity disposes with itself: the tour's, which hears its window and
     * reads a task's terminal through the tour's page, or a test's, which hears what the test feeds it.
     */
    constructor(private readonly traces: string | undefined, private readonly record: Happenings) {
        // a file written, made or deleted, whose event [expectFiles] may wait for; the record notes it as it comes
        const files = vscode.workspace.createFileSystemWatcher('**/*');
        this.subscriptions = [files, files.onDidCreate(uri => this.changed(uri, 'written')), files.onDidChange(uri => this.changed(uri, 'written')),
            files.onDidDelete(uri => this.changed(uri, 'deleted'))];
    }

    /** Takes the watcher's event of [uri], which [change] left so. */
    private changed(uri: vscode.Uri, change: FileChange): void {
        for (const expected of this.expected) {
            if (expected.pending.get(uri.fsPath) !== change) continue;
            expected.pending.delete(uri.fsPath);
            if (expected.pending.size > 0 || expected.marker) continue;
            // the language client's watcher has the event in this same dispatch, and sends it within its next
            // didChangeWatchedFiles, a while later: a request sent now goes to the server before that notification
            const client = getClient();
            const marker = { answered: !client?.isRunning(), server: !!client?.isRunning() };
            expected.marker = marker;
            if (client?.isRunning()) {
                void client.sendRequest('xtc/healthCheck').then(undefined, () => { marker.server = false; })
                    .finally(() => { marker.answered = true; });
            }
        }
    }

    /**
     * Watches for the events of [changes], the source files that the tour is about to write or delete on disk, by
     * their paths, and answers whether the server has received them, which a wait can wait for. The language client
     * sends a file's events to the server a while after the watcher's, and a refactoring that the server proves
     * meanwhile is out of date as they come: as the tour's watcher sees the last of them, in the same dispatch as the
     * client's watcher, a request marks the client's connection, and the next didChangeWatchedFiles that the server
     * receives after it has them. [waiting] says what it still waits for, and [dispose] ends the watch.
     */
    expectFiles(changes: ReadonlyMap<string, FileChange>): { taken: () => Promise<boolean>; waiting: () => string } & vscode.Disposable {
        // the language client watches the sources only
        const expected: ExpectedFiles = { pending: new Map([...changes].filter(([file]) => file.endsWith('.x'))) };
        const watched = expected.pending.size > 0;
        if (watched) this.expected.push(expected);
        return {
            taken: async () => {
                const marker = expected.marker;
                if (!watched || (marker?.answered && !marker.server)) return true;
                if (!marker?.answered) return false;
                await this.readTraces();
                const check = this.healthCheck;
                return check !== undefined && (this.watchedFiles.get(check.pid) ?? -1) > check.sequence;
            },
            waiting: () => expected.pending.size > 0
                ? `the watcher's events of ${[...expected.pending].map(([file, change]) => `${vscode.workspace.asRelativePath(file)} ${change}`).join(', ')}`
                : expected.marker?.answered ? "the server's didChangeWatchedFiles after the marker" : "the marker's answer",
            dispose: () => {
                const at = this.expected.indexOf(expected);
                if (at >= 0) this.expected.splice(at, 1);
            },
        };
    }

    dispose(): void {
        this.subscriptions.forEach(subscription => subscription.dispose());
        this.record.dispose();
    }

    /** Notes that [what] happened now, which the [server] did, or not. */
    happened(what: string, server = false): void {
        if (server) this.serverLast = { what, since: Date.now() };
        else this.record.happened(what);
    }

    /**
     * What is under way now, each with how long it has been: empty when nothing is, nothing is pending, running or
     * drawing, so that a condition that does not hold now will not hold later either. Without [server], for a wait that
     * only the window can satisfy, the server's requests, compiles and what they did are left out.
     */
    async inProgress(server = true): Promise<string[]> {
        await this.readTraces();
        await this.record.look();
        const now = Date.now();
        const ago = (since: number) => `${Math.round((now - since) / 1_000)} s`;
        const last = server ? this.serverLast : undefined;
        return [
            ...(server ? [...this.requests.values()].map(each => `the server's ${each.what}, for ${ago(each.since)}`) : []),
            ...(server ? [...this.compiles.values()].map(each => `the compiler's ${each.what}, for ${ago(each.since)}`) : []),
            ...this.record.underWay(),
            ...(last && now - last.since < QUIET_MS ? [`${last.what}, ${ago(last.since)} ago`] : []),
        ];
    }

    /** What the tour noticed last, of the [server]'s work too or not, for a report of a wait that found nothing in progress. */
    lastEvent(server = true): string {
        const own = this.record.latest();
        const last = server && this.serverLast && this.serverLast.since > own.at ? this.serverLast : { what: own.what, since: own.at };
        return `${last.what}, ${Math.round((Date.now() - last.since) / 1_000)} s ago`;
    }

    /** What a step that has ended left under way, once each: VS Code's requests to the debug adapter, which count for no later one. */
    leftOver(): string[] {
        return this.record.leftOver();
    }

    /** How many of the server's requests of [method] have ended, answered, failed or canceled, as its traces have it. */
    ended(method: string): number {
        return this.ends.get(method) ?? 0;
    }

    /** The server's requests under way, for a report. */
    serverWork(): string[] {
        return [...this.requests.values(), ...this.compiles.values()].map(each => each.what);
    }

    /**
     * Reads what the server's traces have gained since the last read: its requests' and compiles' starts and ends. The
     * work of a server that has ended, as one that a restart replaced, is under way no more. A read follows the one
     * under way, which a wait's condition and its look at what is under way can both ask for.
     */
    private readTraces(): Promise<void> {
        this.reading = this.reading.then(() => this.readNewLines(), () => this.readNewLines());
        return this.reading;
    }

    private async readNewLines(): Promise<void> {
        if (!this.traces) return;
        const files = (await fs.readdir(this.traces, { recursive: true }).catch(() => [] as string[]))
            .filter(file => /lsp-trace-.*\.jsonl$/.test(file)).map(file => path.join(this.traces!, file));
        for (const work of [this.requests, this.compiles]) {
            for (const [key, each] of work) if (each.pid !== undefined && !alive(each.pid)) work.delete(key);
        }
        for (const file of files) {
            const pid = Number(/lsp-trace-(\d+)-/.exec(path.basename(file))?.[1]);
            const stat = await fs.stat(file).catch(() => undefined);
            if (!stat) continue;
            // a rotated file is read on from where its old name was, and the new file by that name from its start
            const identity = `${stat.dev}:${stat.ino}`;
            const size = stat.size;
            // and a file that shrank, as one truncated in place, from its start too
            const read = this.offsets.get(identity) ?? 0;
            const from = read <= size ? read : 0;
            if (size <= from) continue;
            const handle = await fs.open(file, 'r').catch(() => undefined);
            if (!handle) continue;
            try {
                const buffer = Buffer.alloc(size - from);
                const { bytesRead } = await handle.read(buffer, 0, buffer.length, from);
                const text = buffer.subarray(0, bytesRead).toString('utf8');
                // a line still being written is read with the next
                const complete = text.lastIndexOf('\n') + 1;
                this.offsets.set(identity, from + Buffer.byteLength(text.slice(0, complete)));
                for (const line of text.slice(0, complete).split('\n')) this.traced(line, Number.isInteger(pid) ? pid : undefined);
            } finally {
                await handle.close();
            }
        }
    }

    /** Takes one line of the trace of the server [pid] into the work under way. */
    private traced(line: string, pid: number | undefined): void {
        if (!line) return;
        let entry: TraceEntry;
        try {
            entry = JSON.parse(line) as TraceEntry;
        } catch {
            return;
        }
        if (entry.id === undefined || !entry.operation) return;
        const key = `${pid}:${entry.id}`;
        if (!this.spans.has(key)) {
            this.spans.set(key, { operation: entry.operation, parent: entry.parent === undefined ? undefined : `${pid}:${entry.parent}` });
            if (this.spans.size > SPANS) this.spans.delete(this.spans.keys().next().value!);
        }
        const background = this.background(key);
        if (pid !== undefined && entry.sequence !== undefined) this.marks(entry, pid, entry.sequence);
        if (entry.kind === 'lsp-request' && entry.direction !== 'to-client') {
            if (entry.event === 'start') this.requests.set(key, { what: entry.operation, since: Date.now(), pid });
            if (entry.event === 'end') {
                this.requests.delete(key);
                this.ends.set(entry.operation, this.ended(entry.operation) + 1);
            }
            if (!background) this.happened(`the server's ${entry.operation}`, true);
        } else if ((entry.kind === 'compiler-queue' || entry.kind === 'javatools') && !background) {
            if (entry.event === 'submitted' || entry.event === 'start') this.compiles.set(key, { what: entry.operation, since: Date.now(), pid });
            if (entry.event === 'end' || entry.event === 'removed' || entry.event === 'cancel-or-failure-signalled') this.compiles.delete(key);
            this.happened(`the compiler's ${entry.operation}`, true);
        }
    }

    /** Notes [entry] of the server [pid] at [sequence] when it is a marker of [expectFiles], or a file event it waits for. */
    private marks(entry: TraceEntry, pid: number, sequence: number): void {
        if (entry.kind === 'lsp-request' && entry.operation === 'xtc/healthCheck' && entry.event === 'start') {
            const time = Date.parse(entry.time ?? '');
            if (this.healthCheck === undefined || time > this.healthCheck.time) this.healthCheck = { pid, sequence, time };
        }
        if (entry.kind === 'lsp-notification' && entry.operation === 'workspace/didChangeWatchedFiles' && entry.event === 'received') {
            this.watchedFiles.set(pid, Math.max(sequence, this.watchedFiles.get(pid) ?? -1));
        }
    }

    /** Whether the span [key] is, or is for, a request that a client repeats in the background, by its parents. */
    private background(key: string): boolean {
        let span = this.spans.get(key);
        for (let depth = 0; span && depth < 32; depth++) {
            if (BACKGROUND.has(span.operation)) return true;
            span = span.parent === undefined ? undefined : this.spans.get(span.parent);
        }
        return false;
    }
}

/** Whether the process [pid] is still alive. */
function alive(pid: number): boolean {
    try {
        process.kill(pid, 0);
        return true;
    } catch {
        return false;
    }
}
