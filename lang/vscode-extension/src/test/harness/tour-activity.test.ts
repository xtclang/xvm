import * as assert from 'node:assert';
import * as fs from 'node:fs/promises';
import * as os from 'node:os';
import * as path from 'node:path';
import { withoutClock } from '../terminal';
import { Activity } from '../tour/activity';
import { tourWait } from '../tour/tour';
import type { Happenings } from '../uiWait';
import { QUIET_MS, runAs } from '../wait';
import { record } from './records';

/**
 * A tour's activity without traces, and [seen], the record it reads, which the test feeds: the record's clock stands a
 * minute after it began, with nothing since.
 */
async function quiet(): Promise<{ activity: Activity; seen: Happenings }> {
    let clock = 0;
    const seen = record({ now: () => clock });
    const activity = new Activity(undefined, seen);
    // its first look notes the client it finds, none, which is then a minute old too
    await activity.inProgress();
    clock = QUIET_MS;
    return { activity, seen };
}

suite("The tour's activity", () => {
    test("Gradle's progress bar counts without its clock", () => {
        assert.strictEqual(withoutClock('> Task :compileXtc\n<====---> 50% EXECUTING [1m 3s]\n> :runXtc'),
            '> Task :compileXtc\n<====---> 50% EXECUTING\n> :runXtc');
        assert.strictEqual(withoutClock('<-------------> 0% INITIALIZING [42ms]'), withoutClock('<-------------> 0% INITIALIZING [3s]'));
        assert.notStrictEqual(withoutClock('<====---> 50% EXECUTING [3s]'), withoutClock('<=====--> 60% EXECUTING [3s]'));
    });

    test("a wait that only the window can satisfy counts none of the server's work, from a trace of the server's", async () => {
        const traces = await fs.mkdtemp(path.join(os.tmpdir(), 'xtc-harness-traces-'));
        await fs.writeFile(path.join(traces, `lsp-trace-${process.pid}-1.jsonl`), JSON.stringify({
            sequence: 1, time: new Date().toISOString(), id: 7, kind: 'lsp-request', operation: 'textDocument/hover', event: 'start',
            direction: 'from-client',
        }) + '\n');
        const activity = new Activity(traces, record());
        try {
            const all = await activity.inProgress();
            assert.ok(all.some(each => each.startsWith("the server's textDocument/hover")), all.join('; '));
            const window = await activity.inProgress(false);
            assert.ok(!window.some(each => each.includes("server's")), window.join('; '));
            assert.doesNotMatch(activity.lastEvent(false), /server's/);
        } finally {
            activity.dispose();
            await fs.rm(traces, { recursive: true, force: true });
        }
    });

    test("the debug adapter's requests count for the step that made them, until their answers", async () => {
        const { activity, seen } = await quiet();
        try {
            await runAs({ step: 'the first' }, async () => {
                seen.toAdapter('session', { type: 'request', seq: 3, command: 'continue' });
                seen.toAdapter('session', { type: 'request', seq: 4, command: 'evaluate' });
                assert.deepStrictEqual(await activity.inProgress(),
                    ["the debug adapter's continue, which has not answered", "the debug adapter's evaluate, which has not answered"]);
                seen.fromAdapter('session', { type: 'response', request_seq: 3, command: 'continue' });
                assert.deepStrictEqual(await activity.inProgress(), ["the debug adapter's evaluate, which has not answered"]);
            });
            assert.deepStrictEqual(activity.leftOver(), ["the debug adapter's evaluate"], 'What the first step left unanswered is reported');
            await runAs({ step: 'the next' }, async () => {
                assert.deepStrictEqual(await activity.inProgress(), [], "The first step's request is no work of the next one's");
            });
        } finally {
            activity.dispose();
        }
    });

    test('a launch or an attach that the debug adapter has not answered counts not at all, as it waits for its program', async () => {
        const { activity, seen } = await quiet();
        try {
            await runAs({ step: 'the debugging' }, async () => {
                // as a Gradle task's program, which counts by what the task and the program show, and may wait for input
                seen.toAdapter('session', { type: 'request', seq: 1, command: 'launch' });
                seen.toAdapter('session', { type: 'request', seq: 2, command: 'attach' });
                assert.deepStrictEqual(await activity.inProgress(), []);
            });
        } finally {
            activity.dispose();
        }
    });

    test('a wait whose condition does not answer goes on, and says so in its reports, until it answers', async () => {
        let answer: (held: boolean) => void = () => undefined;
        const reports: string[] = [];
        // a report at every look, which the tour makes every minute; nothing else is under way
        await tourWait('The harness waits', () => new Promise<boolean>(resolve => { answer = resolve; }), async () => [], line => {
            reports.push(line);
            answer(true);
        }, { answerMs: 1, reportMs: 0 });
        assert.ok(reports.length > 0 && reports[0].includes('its read, which has not answered'), reports.join('\n'));
    });
});
