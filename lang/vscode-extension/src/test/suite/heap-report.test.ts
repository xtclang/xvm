// The heap report commands' behavior, with the server's connection and the editor's windows stood in for: a refused or
// failed request is logged and shown with the server's reason, and only a dump is asked for behind a progress
// notification, as it takes a full collection, the dump and its parse.

import * as assert from 'node:assert';
import { DUMP_PROGRESS, heapReport, HeapReport, HeapReportConnection, HeapReportUi } from '../../heap-report';

/** The stand-in windows, and what they were asked to show. */
function recordingUi() {
    const logged: string[] = [];
    const errors: string[] = [];
    const progress: string[] = [];
    const shown: string[] = [];
    const ui: HeapReportUi = {
        log: { info: (message: string) => { logged.push(message); }, error: (message: string) => { logged.push(message); } },
        information: () => undefined,
        error: message => { errors.push(message); },
        show: async path => { shown.push(path); },
        progress: (title, task) => { progress.push(title); return task(); },
    };
    return { ui, logged, errors, progress, shown };
}

/** A running server's connection that answers each request by [answer]. */
function connection(answer: (params: unknown) => Promise<unknown>): HeapReportConnection {
    return { isRunning: () => true, sendRequest: <R>(_method: string, params: unknown) => answer(params) as Promise<R> };
}

suite('Heap report commands', () => {
    test('a refused request is logged and shown with the server\'s reason, and answers nothing', async () => {
        const { ui, logged, errors } = recordingUi();
        const refusal = 'A heap dump is being taken and analyzed already; ask again once its report is written';
        const answer = await heapReport(connection(async () => { throw new Error(refusal); }), ui, true);
        assert.strictEqual(answer, undefined);
        assert.ok(errors.some(message => message.includes(refusal)), errors.join('\n'));
        assert.ok(logged.some(message => message.includes(refusal)), logged.join('\n'));
    });

    test('a dump is asked for behind a progress notification, a walk is not, and each report is opened', async () => {
        const { ui, progress, shown } = recordingUi();
        const asked: unknown[] = [];
        const server = connection(async params => {
            asked.push(params);
            return { path: '/tmp/heap-report.txt', summary: 'totals' } satisfies HeapReport;
        });
        await heapReport(server, ui, false);
        assert.deepStrictEqual(progress, []);
        await heapReport(server, ui, true, true);
        assert.deepStrictEqual(progress, [DUMP_PROGRESS]);
        assert.deepStrictEqual(asked, [{ dump: false, keepDump: false }, { dump: true, keepDump: true }]);
        assert.deepStrictEqual(shown, ['/tmp/heap-report.txt', '/tmp/heap-report.txt']);
    });
});
