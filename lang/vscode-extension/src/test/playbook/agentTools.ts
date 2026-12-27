import * as assert from 'node:assert';
import * as vscode from 'vscode';
import * as fs from './disk';
import { eventually, playbook } from './support';

/** The text that the tool [name] answers with, called as an agent's host calls it. */
async function call(name: string, input: object): Promise<string> {
    const result = await vscode.lm.invokeTool(name, { input, toolInvocationToken: undefined });
    return result.content.map(part => part instanceof vscode.LanguageModelTextPart ? part.value : '').join('\n');
}

/** X367, registered after X366 in catalog order: a coding agent uses the Ecstasy tools that the extension registers. */
export function agentToolCases(): void {
    playbook('X367', async (workspace, data) => {
        const document = await workspace.module(data.file, data.source, data.module);
        const file = document.uri.fsPath;
        const problems = () => call('xtc_diagnostics', { paths: [file] });
        const registered = vscode.lm.tools.map(tool => tool.name);
        assert.deepStrictEqual(data.tools.filter(tool => !registered.includes(tool)), [], 'The tools that VS Code does not have');

        // the editor's text, which is not saved
        await workspace.replace(document, data.source.replace(data.right, data.wrong));
        const unsaved = await problems();
        assert.ok(unsaved.includes(data.wrong), `The unsaved error: ${unsaved}`);
        assert.strictEqual(await fs.readFile(file, 'utf8'), data.source, 'A tool that only reads saved the file');

        // an edit, of the editor's text, which it saves
        await workspace.replace(document, data.source.replace(data.right, data.typed));
        await call('xtc_rename', { symbol: data.symbol, newName: data.newName });
        assert.strictEqual(await fs.readFile(file, 'utf8'), data.renamed, 'The renamed file');
        await eventually(async () => document.getText(), text => text === data.renamed, 'The editor has the rename');

        // the agent's own edit of the file, on disk
        await fs.writeFile(file, data.renamed.replace(data.typed, data.wrong));
        const written = await problems();
        assert.ok(written.includes(data.wrong), `The error written to disk: ${written}`);
        await fs.writeFile(file, data.renamed);
        await eventually(async () => document.getText(), text => text === data.renamed, "The editor has the agent's second edit");

        const run = await call('xtc_run', { module: data.module });
        assert.ok(run.includes(data.output), `The program's output: ${run}`);

        // a group of tools, which is on until the user turns it off, and one that is off at first; VS Code lists the tools
        // of both to extensions all the same
        const members = () => call(data.groupTool, { symbol: data.module });
        await assert.rejects(call(data.offTool, { module: data.module }), new RegExp(`${data.offTool} is off`), `${data.offTool} is on`);
        const settings = vscode.workspace.getConfiguration('xtc.agents');
        await settings.update('toolGroups', [], vscode.ConfigurationTarget.Global);
        try {
            await assert.rejects(members, new RegExp(`${data.groupTool} is off.*"${data.group}"`), `${data.groupTool} is still on`);
        } finally {
            await settings.update('toolGroups', undefined, vscode.ConfigurationTarget.Global);
        }
        const answer = await members();
        assert.ok(answer.includes(data.newName), `The module's members: ${answer}`);
    });
}
