import { type Dirent, mkdirSync, readdirSync, watch, writeFileSync } from 'node:fs';
import * as path from 'node:path';

/**
 * The file that keeps a server session's logs and traces for the rest of the run, a failed case's too: a server that
 * starts deletes the sessions of all but the newest five that have ended (ServerLogs.prune in the language server),
 * and a run of every case ends dozens of them, but it deletes no session that holds a file which no server writes.
 */
const MARK = 'kept-by-playbook';

/** The server's name of a session's directory. */
const SESSION = /^server-\d+-\d+$/;

/**
 * Keeps every session of the run's server logs, [directory]: each as it begins, which the directory's watcher reports,
 * and one that the watcher missed whenever [keep] is called, as at each case's start and end. Says in [report] which
 * session it listed but found deleted before it could mark it, which it could not mark and why, and why the watcher
 * failed, should it; a session that a server deletes before the playbook lists it leaves no line. [end], at the run's
 * end, says how many sessions it kept, and which of them a prune emptied while the playbook marked it.
 */
export function keepServerLogs(directory: string, report: (line: string) => void): { keep: () => void; end: () => void } {
    const kept = new Set<string>();
    const keep = () => {
        let entries: Dirent[];
        try {
            entries = readdirSync(directory, { withFileTypes: true });
        } catch (error) {
            report(`the server logs in ${directory} could not be listed: ${error}`);
            return;
        }
        for (const entry of entries) {
            if (!entry.isDirectory() || !SESSION.test(entry.name)) continue;
            try {
                writeFileSync(path.join(directory, entry.name, MARK), 'The playbook keeps every server log of its run.\n', { flag: 'wx' });
                kept.add(entry.name);
            } catch (error) {
                const code = (error as NodeJS.ErrnoException).code;
                if (code === 'EEXIST') kept.add(entry.name);
                else if (code === 'ENOENT') report(`the server logs of ${entry.name} were deleted before the playbook could keep them`);
                else report(`the server logs of ${entry.name} could not be kept: ${error}`);
            }
        }
    };
    const end = () => {
        keep();
        // every server has written its log by now: a session that holds the mark alone lost its logs to a prune
        const emptied = [...kept].filter(name => {
            try {
                return readdirSync(path.join(directory, name)).every(file => file === MARK);
            } catch {
                return true;
            }
        });
        report(`kept the server logs of ${kept.size} sessions in ${directory}` +
            (emptied.length ? `; a prune deleted those of ${emptied.join(', ')} as the playbook marked them` : ''));
    };
    mkdirSync(directory, { recursive: true });
    try {
        watch(directory, keep).on('error', error => report(`the server logs' watcher failed: ${error}`)).unref();
    } catch (error) {
        report(`the server logs' watcher could not start, so they are kept at each case's start and end only: ${error}`);
    }
    keep();
    return { keep, end };
}
