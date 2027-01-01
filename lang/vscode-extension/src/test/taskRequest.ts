import * as assert from 'node:assert';
import * as vscode from 'vscode';
import type { LanguageClient } from 'vscode-languageclient/node';
import { endAllRuns } from '../embedded-execution';

/** A request of a task to the language server. */
export interface TaskRequest {
    method: string;
    params: unknown;
}

/**
 * What the task that [make] makes with a client asks the language server for, once its terminal opens, as VS Code opens it
 * when it runs the task, through the callback that the task's execution was made with.
 */
export async function requested(make: (client: () => LanguageClient) => vscode.Task | undefined): Promise<TaskRequest> {
    let asked: (request: TaskRequest) => void;
    const request = new Promise<TaskRequest>(resolve => { asked = resolve; });
    const sendRequest = async (method: string, params: { runId: string }) => {
        asked({ method, params });
        return { runId: params.runId };
    };
    const execution = make(() => ({ isRunning: () => true, sendRequest }) as unknown as LanguageClient)?.execution;
    assert.ok(execution instanceof vscode.CustomExecution, 'The task runs in the language server');
    const terminal = await (execution as unknown as { callback: () => Promise<vscode.Pseudoterminal> }).callback();
    terminal.open(undefined);
    try {
        return await request;
    } finally {
        endAllRuns('The test asks no server');
    }
}
