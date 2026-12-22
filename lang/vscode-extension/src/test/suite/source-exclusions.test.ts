// What the language server's discovery leaves out of the workspace, beside its own rules: the compiler's section that
// the client answers and sends carries, as its exclude globs, the patterns of files.exclude that are true and the user's
// xtc.compiler.exclude, once each.

import * as assert from 'node:assert';
import * as vscode from 'vscode';
import { compilerConfiguration } from '../../lsp-client';
import { enabledPatterns } from '../../source-exclusions';

suite('Source exclusions', () => {
    test('a files.exclude pattern is on only when it is true, not false or a when clause', () => {
        assert.deepStrictEqual(enabledPatterns({ '**/generated': true, 'vendor/**': false, '**/*.js': { when: '$(basename).ts' } }), ['**/generated']);
        assert.deepStrictEqual(enabledPatterns(undefined), []);
        assert.deepStrictEqual(enabledPatterns(['**/generated']), []);
    });

    test('the compiler section sends the files.exclude patterns that are true, and not those that are false', async () => {
        const files = vscode.workspace.getConfiguration('files');
        const compiler = vscode.workspace.getConfiguration('xtc.compiler');
        const before = files.inspect('exclude')?.workspaceValue;
        const own = compiler.inspect('exclude')?.workspaceValue;
        try {
            await files.update('exclude', { '**/generated-on': true, 'vendor-off/**': false }, vscode.ConfigurationTarget.Workspace);
            await compiler.update('exclude', ['third_party/**', '**/generated-on'], vscode.ConfigurationTarget.Workspace);
            const sent = compilerConfiguration().exclude;
            assert.ok(sent.includes('**/generated-on'), `true is sent: ${sent}`);
            assert.ok(!sent.includes('vendor-off/**'), `false is not: ${sent}`);
            assert.ok(sent.includes('third_party/**'), `xtc.compiler.exclude is sent: ${sent}`);
            assert.strictEqual(new Set(sent).size, sent.length, `once each: ${sent}`);
        } finally {
            await files.update('exclude', before, vscode.ConfigurationTarget.Workspace);
            await compiler.update('exclude', own, vscode.ConfigurationTarget.Workspace);
        }
        assert.ok(!compilerConfiguration().exclude.includes('**/generated-on'));
    });
});
