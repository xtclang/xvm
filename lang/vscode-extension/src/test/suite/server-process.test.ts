import * as assert from 'node:assert';
import { once } from 'node:events';

import { ServerProcess } from '../../server-process';

/** The end of a server that does not end by itself. */
suite('The server process', () => {
    test('a server that does not end in time is killed, and a process that it started is not', async () => {
        // as Gradle's daemon, which the server starts
        const script = `const daemon = require('node:child_process').spawn(process.execPath, ['-e', 'setInterval(() => {}, 1000)'], { stdio: 'ignore' });
            console.log(daemon.pid); setInterval(() => {}, 1000);`;
        const server = new ServerProcess(process.execPath, ['-e', script], process.cwd(), 0, { ELECTRON_RUN_AS_NODE: '1' });
        const { process: started } = await server.start();
        const [printed] = await once(started.stdout!, 'data');
        const daemon = Number(String(printed));
        try {
            const exited = once(started, 'exit');
            server.end();
            await exited;
            assert.doesNotThrow(() => process.kill(daemon, 0));
        } finally {
            process.kill(daemon);
        }
    });
});
