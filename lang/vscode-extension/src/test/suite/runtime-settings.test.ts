import * as assert from 'node:assert';
import * as vscode from 'vscode';
import {
    ADAPTIVE_JVM_OPTIONS, folderXdkOption, memoryJvmOptions, runtimeServerOptions, validateFolderXdk, validateJvmOptions, validateLogRetention
} from '../../runtime-settings';

suite('Machine-local JVM options', () => {
    test('supported tuning remains separate arguments', () => {
        const options = ['-Xms256M', '-Xmx2G', '-Xss1M', '-XX:ActiveProcessorCount=4', '-XX:+UseG1GC'];
        assert.deepStrictEqual(validateJvmOptions(options), options);
    });
    test('launch overrides conflicting collectors and impossible heaps are rejected', () => {
        for (const options of [['-jar'], ['@options'], ['-Dxtc.adapter=mock'], ['-javaagent:agent.jar'], ['-Xmx1G -Xss1M'], ['-Xmx2G', '-Xmx1G'], ['-Xms2G', '-Xmx1G'], ['-XX:+UseG1GC', '-XX:+UseZGC'], ['-Xmx999999999999999999999G']]) assert.throws(() => validateJvmOptions(options));
    });
    test('the memory policy gives the JVM\'s own heap, a chosen maximum, or ZGC that adapts, unless the options choose', () => {
        assert.deepStrictEqual(memoryJvmOptions([], 'default', ''), []);
        assert.deepStrictEqual(memoryJvmOptions(['-Xss1M'], 'default', '4G'), ['-Xmx4G']);
        assert.deepStrictEqual(memoryJvmOptions([], 'adaptive', '4G'), ADAPTIVE_JVM_OPTIONS);
        for (const options of [['-Xmx2G'], ['-XX:+UseG1GC'], ['-XX:+UseZGC']]) assert.deepStrictEqual(memoryJvmOptions(options, 'adaptive', ''), []);
        assert.throws(() => memoryJvmOptions([], 'default', 'lots'));
    });
    test('retention rejects malformed values and impossible caps', () => {
        assert.strictEqual(validateLogRetention({ historyDays: 2 }).historyDays, 2);
        for (const value of [null, [], { historyDays: 0 }, { historyDays: 1.5 }, { totalSizeMb: 1 }, { retainedSessions: 21 }, { typo: 2 }]) assert.throws(() => validateLogRetention(value));
    });
    test('the XDK of the folders without a Gradle build reaches the server only where one is named', () => {
        for (const path of [undefined, '', '  ', 5, ['/opt/xdk']]) assert.strictEqual(folderXdkOption(path), undefined);
        assert.strictEqual(folderXdkOption(' /opt/xdk with space '), '/opt/xdk with space');
    });
    test('a folder XDK that is not text is rejected, as the checks before a restart reject it', () => {
        for (const path of [undefined, null, '', '/opt/xdk']) assert.doesNotThrow(() => validateFolderXdk(path));
        for (const path of [5, true, ['/opt/xdk'], { path: '/opt/xdk' }]) assert.throws(() => validateFolderXdk(path), /xtc\.server\.folderXdk/);
    });
    test('the user\'s library settings and folder XDK become the server\'s options, and a workspace cannot set the folder XDK', async () => {
        const settings = vscode.workspace.getConfiguration('xtc');
        const previous = ['server.folderXdk', 'server.replaceLibraries'].map(name => settings.inspect(name)?.globalValue);
        const libraries = { compileLibraries: true, replaceLibraries: true };
        try {
            assert.deepStrictEqual(runtimeServerOptions(), libraries);
            await settings.update('server.replaceLibraries', false, vscode.ConfigurationTarget.Global);
            await settings.update('server.folderXdk', '/opt/xdk', vscode.ConfigurationTarget.Global);
            assert.deepStrictEqual(runtimeServerOptions(), { ...libraries, replaceLibraries: false, folderXdk: '/opt/xdk' });
            await settings.update('server.replaceLibraries', undefined, vscode.ConfigurationTarget.Global);
            await settings.update('server.folderXdk', undefined, vscode.ConfigurationTarget.Global);
            // a machine setting, which VS Code writes only into the user's settings
            await assert.rejects(Promise.resolve(settings.update('server.folderXdk', '/workspace/xdk', vscode.ConfigurationTarget.Workspace)));
            assert.deepStrictEqual(runtimeServerOptions(), libraries);
        } finally {
            await settings.update('server.folderXdk', previous[0], vscode.ConfigurationTarget.Global);
            await settings.update('server.replaceLibraries', previous[1], vscode.ConfigurationTarget.Global);
        }
    });
});
