import * as vscode from 'vscode';

/** What `xtc/heapReport` answers: the report's file, its totals, and with a dump what the dump took and where it is kept. */
export interface HeapReport {
    path: string;
    summary: string;
    dump?: string;
    dumpPath?: string;
}

/** The connection to the server, as far as a heap report needs it. */
export interface HeapReportConnection {
    isRunning(): boolean;
    sendRequest<R>(method: string, params: unknown): Promise<R>;
}

/** Where a heap report shows itself: the server's output channel and the editor's own windows, which tests stand in for. */
export interface HeapReportUi {
    log: Pick<vscode.LogOutputChannel, 'info' | 'error'>;
    information(message: string): void;
    error(message: string): void;
    show(path: string): Thenable<unknown>;
    progress<R>(title: string, task: () => Promise<R>): Thenable<R>;
}

/** What the progress notification of a heap dump says, which can take minutes. */
export const DUMP_PROGRESS = 'Ecstasy — server heap dump: a full collection, the dump, and its parse in a JVM of its own';

/**
 * Asks the server for a heap report, what its caches hold by folder, module and cache, and opens the file that the
 * server writes it to; with [dump], the analysis of a dump of its heap too, behind a progress notification. A refused
 * or failed request is logged and shown with the server's reason, rather than as VS Code's generic failure of a command.
 */
export async function heapReport(connection: HeapReportConnection | undefined, ui: HeapReportUi, dump: boolean, keepDump = false)
    : Promise<HeapReport | undefined> {
    if (!connection?.isRunning()) {
        ui.information('The Ecstasy language server is not running; opening an Ecstasy file starts it.');
        return undefined;
    }
    const request = () => connection.sendRequest<HeapReport>('xtc/heapReport', { dump, keepDump });
    try {
        const report = await (dump ? ui.progress(DUMP_PROGRESS, request) : request());
        ui.log.info(`Ecstasy server heap report: ${report.summary} (${report.path})${report.dump ? ` ${report.dump}` : ''}`);
        await ui.show(report.path);
        return report;
    } catch (error) {
        const reason = error instanceof Error ? error.message : String(error);
        ui.log.error(`Ecstasy server heap report failed: ${reason}`);
        ui.error(`Ecstasy server heap report failed: ${reason}`);
        return undefined;
    }
}

/** The editor's own windows and [log], for [heapReport]. */
export function editorUi(log: vscode.LogOutputChannel): HeapReportUi {
    return {
        log,
        information: message => void vscode.window.showInformationMessage(message),
        error: message => void vscode.window.showErrorMessage(message),
        show: path => vscode.window.showTextDocument(vscode.Uri.file(path), { preview: false }),
        progress: (title, task) => vscode.window.withProgress({ location: vscode.ProgressLocation.Notification, title }, task),
    };
}
