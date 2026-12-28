import * as assert from 'node:assert';
import * as vscode from 'vscode';
import { editScenario, scenarioOffset, scenarioRegex, shared } from './shared';
import { diagnostics, diagnosticCode, eventually, fixture, hover, nextProblem, noErrors, playbook, position, symbolDetails, symbolNames, symbols, targetNames, targets } from './support';

export function navigationCases(): void {
    playbook('X1', async (workspace, data) => {
        const document = await workspace.open(data.file);
        await noErrors(document.uri);
        const outline = await symbols(document);
        const names = symbolNames(outline);
        for (const name of data.symbolNames) {
            assert.ok(names.some(value => value.includes(name)), `${name} in outline: ${names}`);
        }
        const details = symbolDetails(outline);
        assert.ok(details.includes(data.signature), `${data.signature} in outline: ${details}`);
        const folds = await vscode.commands.executeCommand<vscode.FoldingRange[]>('vscode.executeFoldingRangeProvider', document.uri);
        assert.ok(folds && folds.length >= data.minimumFolds);
        const at = position(document, data.anchor, data.offset);
        const selections = await vscode.commands.executeCommand<vscode.SelectionRange[]>('vscode.executeSelectionRangeProvider', document.uri, [at]);
        assert.ok(selections?.[0]?.parent);
        assert.ok(selections[0].range.contains(at));
        assert.ok(selections[0].parent.range.contains(selections[0].range));
    });

    playbook('X2', async workspace => {
        const scenario = shared.diagnostics;
        const document = await workspace.open(scenario.file);
        for (const expected of scenario.errors) {
            const text = editScenario(fixture(scenario.file), expected.edit);
            await workspace.replace(document, text);
            const errors = await diagnostics(document.uri, values => values.some(item => vscode.DiagnosticSeverity[item.severity].toUpperCase() === expected.severity), 'Expected compiler errors');
            assert.ok(errors.every(item => diagnosticCode(item).startsWith(expected.codePrefix)));
            assert.ok(errors.some(item => item.message.toLowerCase().includes(expected.messageContains.toLowerCase())));
            const start = scenarioOffset(text, expected.rangeStart);
            const end = scenarioOffset(text, expected.rangeEnd);
            assert.ok(errors.some(item => document.offsetAt(item.range.start) >= start && document.offsetAt(item.range.start) <= end));
            assert.ok(errors.every(item => item.range.start.line > 0));
            assert.ok(errors.every(item => !item.range.isEmpty && item.source === 'Ecstasy'));
            await nextProblem(document, errors);
            await workspace.replace(document, fixture(scenario.file));
            await noErrors(document.uri);
        }
        await workspace.replace(document, fixture(scenario.file) + scenario.cleanAppend);
        await noErrors(document.uri);
    });

    playbook('X3', async (workspace, data) => {
        const document = await workspace.open(data.file);
        const narrowed = position(document, data.narrowUse, data.offset);
        const original = position(document, data.wideUse, data.offset);
        assert.match(await hover(document, narrowed), scenarioRegex(data.narrowedType));
        assert.match(await hover(document, original), scenarioRegex(data.declaredType));
        const a = await targets(document, 'Definition', narrowed);
        const b = await targets(document, 'Definition', original);
        assert.strictEqual(a.length, data.targetCount);
        assert.deepStrictEqual(a, b);
        assert.strictEqual(a[0].range.start.line, position(document, data.declaration, data.offset).line);
    });

    playbook('X4', async (workspace, data) => {
        const scenario = shared.definitions;
        const document = await workspace.open(scenario.file);
        const [local, property] = scenario.locations.map(location => document.positionAt(scenarioOffset(document.getText(), location.cursor)));
        const localDefinition = await targets(document, 'Definition', local);
        const propertyDefinition = await targets(document, 'Definition', property);
        assert.deepStrictEqual(await targets(document, 'Declaration', local), localDefinition);
        assert.deepStrictEqual(await targets(document, 'Declaration', property), propertyDefinition);
        assert.strictEqual(localDefinition.length, data.targetCount);
        assert.strictEqual(propertyDefinition.length, data.targetCount);
        assert.ok(!localDefinition[0].range.isEqual(propertyDefinition[0].range));
        for (const [index, definition] of [localDefinition[0], propertyDefinition[0]].entries()) {
            const expected = scenario.locations[index];
            assert.strictEqual(definition.uri.toString(), workspace.uri(expected.targetFile).toString());
            assert.strictEqual(document.offsetAt(definition.range.start), scenarioOffset(fixture(expected.targetFile), expected.target));
        }
        for (const [at, excluded] of [[local, property], [property, local]]) {
            const references = await vscode.commands.executeCommand<vscode.Location[]>('vscode.executeReferenceProvider', document.uri, at);
            assert.ok(references?.some(item => item.range.contains(at)));
            assert.ok(references.every(item => !item.range.contains(excluded)));
            const highlights = await vscode.commands.executeCommand<vscode.DocumentHighlight[]>('vscode.executeDocumentHighlights', document.uri, at);
            assert.ok(highlights?.some(item => item.range.contains(at)));
            assert.ok(highlights.every(item => !item.range.contains(excluded)));
        }
    });

    playbook('X5', async (workspace, data) => {
        const document = await workspace.open(data.file);
        assert.deepStrictEqual(await targetNames(await targets(document, 'Definition', position(document, data.libraryType))), [data.libraryTarget]);
        await workspace.replace(document, fixture(data.file).slice(0, fixture(data.file).lastIndexOf(data.missingCloser)));
        await diagnostics(document.uri, values => values.some(item => diagnosticCode(item).startsWith(data.parserCodePrefix)), 'Parser recovery diagnostic');
        assert.ok(symbolNames(await symbols(document)).some(name => name.includes(data.retainedSymbol)));
        assert.ok((await vscode.commands.executeCommand<vscode.FoldingRange[]>('vscode.executeFoldingRangeProvider', document.uri))?.length);
        const at = position(document, data.anchor, data.offset);
        assert.ok((await vscode.commands.executeCommand<vscode.SelectionRange[]>('vscode.executeSelectionRangeProvider', document.uri, [at]))?.length);
        assert.deepStrictEqual(await targets(document, 'Definition', at), []);
        await workspace.replace(document, fixture(data.file));
        await noErrors(document.uri);
    });
}

/**
 * X350, registered after X349 in catalog order: in a bundled library's source, which Go to Definition opened, Go to
 * Definition on a call goes to the method another source of the library declares, which only the library's whole
 * compile resolves. On a library's interface and its method, Go to Implementation, the references and the type and call
 * hierarchies find the workspace's class, uses and caller, which the library's own compile does not have.
 */
export function libraryNavigationCases(): void {
    playbook('X350', async (workspace, data) => {
        // a module of the workspace, as what implements a library's interface is asked of its modules
        const document = await workspace.module(data.file, data.source, data.module);
        // as a user opens it: Go to Definition on a library type opens the library's source, read-only, at its declaration
        const library = await revealDefinition(document, position(document, data.libraryType), data.librarySource);
        assert.strictEqual(library.document.uri.scheme, 'ecstasy-library', 'Bundled source uses the read-only content provider');
        const declared = library.document.lineAt(library.selection.start.line).text;
        assert.ok(declared.startsWith(data.libraryDeclaration), `${data.libraryType} opens at ${JSON.stringify(declared)}`);

        // a call in a method body to a method of another source of the library, which the copy compiled on its own,
        // with only its imports and type names, cannot resolve; the query waits for the library's compile
        const call = position(library.document, data.call, data.callOffset);
        const found = await targets(library.document, 'Definition', call);
        assert.strictEqual(found.length, 1, `Definition of ${data.target} in ${library.document.uri}: ${JSON.stringify(found)}`);
        assert.ok(found[0].uri.path.endsWith(`/${data.targetSource}`), found[0].uri.toString());
        assert.strictEqual(found[0].uri.scheme, 'ecstasy-library', 'The method is in the library source, read-only too');
        assert.deepStrictEqual(await targetNames(found), [data.target]);
        const target = await vscode.workspace.openTextDocument(found[0].uri);
        assert.ok(target.lineAt(found[0].range.start.line).text.includes(data.targetDeclaration), target.lineAt(found[0].range.start.line).text);
        const opened = await revealDefinition(library.document, call, data.targetSource);
        assert.deepStrictEqual([opened.selection.start.line, opened.selection.start.character],
            [found[0].range.start.line, found[0].range.start.character], 'Go to Definition opens the declaration');

        // hover, which also needs the whole compile: the copy on its own describes only its own declarations
        const shown = await hover(library.document, call);
        assert.ok(shown.includes(data.hover), `Hover of ${data.target}: ${shown}`);

        // what of the workspace implements a library's interface, asked in the library's source of it and of its method
        const declaring = (await revealDefinition(document, position(document, data.interface), data.interfaceSource)).document;
        assert.strictEqual(declaring.uri.scheme, 'ecstasy-library', 'The interface is in the read-only library source');
        const declaration = position(declaring, data.interfaceDeclaration, 'interface '.length);
        const method = position(declaring, data.interfaceMethod, 'void '.length);
        for (const [at, name] of [[declaration, data.implementation], [method, data.implementationMethod]] as const) {
            const implementations = await targets(declaring, 'Implementation', at);
            assert.deepStrictEqual(await targetNames(implementations), [name], `Implementations in ${declaring.uri}`);
            assert.strictEqual(implementations[0].uri.toString(), document.uri.toString());
        }
        const items = await vscode.commands.executeCommand<vscode.TypeHierarchyItem[]>('vscode.prepareTypeHierarchy', declaring.uri, declaration);
        assert.deepStrictEqual(items.map(item => item.name), [data.interface]);
        const subtypes = await vscode.commands.executeCommand<vscode.TypeHierarchyItem[]>('vscode.provideSubtypes', items[0]);
        assert.deepStrictEqual(subtypes.filter(item => item.uri.toString() === document.uri.toString()).map(item => item.name), [data.implementation]);
        assert.ok(subtypes.some(item => item.name === data.librarySubtype && item.uri.scheme === 'ecstasy-library'),
            `The library's own subtypes: ${subtypes.map(item => `${item.name} ${item.uri}`)}`);

        // who uses it, the library's sources and then the workspace's, and who calls its method
        const uses = await vscode.commands.executeCommand<vscode.Location[]>('vscode.executeReferenceProvider', declaring.uri, declaration) ?? [];
        assert.ok(uses.some(use => use.uri.scheme === 'ecstasy-library' && use.uri.path.endsWith(`/${data.libraryUser}`)),
            `The library's own uses: ${uses.map(use => use.uri)}`);
        assert.deepStrictEqual(uses.filter(use => use.uri.toString() === document.uri.toString()).map(use => use.range.start.line), data.useLines);
        const called = await vscode.commands.executeCommand<vscode.CallHierarchyItem[]>('vscode.prepareCallHierarchy', declaring.uri, method);
        assert.deepStrictEqual(called.map(item => item.name), [data.implementationMethod]);
        const callers = await vscode.commands.executeCommand<vscode.CallHierarchyIncomingCall[]>('vscode.provideIncomingCalls', called[0]);
        assert.deepStrictEqual(callers.filter(call => call.from.uri.toString() === document.uri.toString()).map(call => call.from.name), [data.caller]);
    });
}

/** X356, registered after X355 in catalog order: Go to Symbol in Workspace finds the XDK's declarations. */
export function librarySymbolCases(): void {
    playbook('X356', async (workspace, data) => {
        await workspace.module(data.file, data.source, data.module);
        const found = await vscode.commands.executeCommand<vscode.SymbolInformation[]>('vscode.executeWorkspaceSymbolProvider', data.query) ?? [];
        const declared = found.filter(symbol => symbol.name === data.query && symbol.location.uri.path.endsWith(`/${data.librarySource}`));
        assert.strictEqual(declared.length, 1, `${data.query} in ${data.librarySource}: ${JSON.stringify(found.map(symbol => `${symbol.name} ${symbol.location.uri}`))}`);
        assert.strictEqual(declared[0].location.uri.scheme, 'ecstasy-library', 'The declaration is in the read-only library source');
        // the declaration names its container, as the server writes it, and a qualified query finds it too
        assert.strictEqual(declared[0].containerName, data.container, `${data.query}'s container`);
        const qualified = await vscode.commands.executeCommand<vscode.SymbolInformation[]>('vscode.executeWorkspaceSymbolProvider', data.qualifiedQuery) ?? [];
        assert.strictEqual(qualified.filter(symbol => symbol.name === data.query && symbol.location.uri.path.endsWith(`/${data.librarySource}`)).length, 1,
            `${data.qualifiedQuery}: ${JSON.stringify(qualified.map(symbol => `${symbol.containerName} ${symbol.name}`))}`);
        const library = await vscode.workspace.openTextDocument(declared[0].location.uri);
        assert.ok(library.getText().includes(data.declaration), `${data.declaration} in ${library.uri}`);
    });
}

/** X358, registered after X357 in catalog order: hover of the XDK's types and methods shows their doc comments. */
export function libraryDocumentationCases(): void {
    playbook('X358', async (workspace, data) => {
        const document = await workspace.module(data.file, data.source, data.module);
        for (const { anchor, offset, documentation } of data.hovers) {
            assert.match(await hover(document, position(document, anchor, offset)), scenarioRegex(documentation), anchor);
        }
    });
}

/**
 * X359, registered after X358 in catalog order: Go to Definition on a named argument of a method of the XDK opens its
 * parameter in the library's read-only source.
 */
export function libraryArgumentCases(): void {
    playbook('X359', async (workspace, data) => {
        const document = await workspace.module(data.file, data.source, data.module);
        const at = position(document, data.anchor);
        const found = await targets(document, 'Definition', at);
        assert.strictEqual(found.length, 1, JSON.stringify(found));
        assert.strictEqual(found[0].uri.scheme, 'ecstasy-library', 'The parameter is in the library source, read-only');
        assert.ok(found[0].uri.path.endsWith(`/${data.librarySource}`), found[0].uri.toString());
        assert.deepStrictEqual(await targetNames(found), [data.name]);
        const library = await revealDefinition(document, at, data.librarySource);
        const declared = library.document.lineAt(library.selection.start.line).text;
        assert.ok(declared.includes(data.declaration), declared);
        assert.deepStrictEqual([library.selection.start.line, library.selection.start.character],
            [found[0].range.start.line, found[0].range.start.character], 'Go to Definition opens the parameter');
    });
}

/** Go to Definition, as F12 runs it, at [at] in [document]; the editor it opens on [source], a path's end. */
async function revealDefinition(document: vscode.TextDocument, at: vscode.Position, source: string): Promise<vscode.TextEditor> {
    await vscode.window.showTextDocument(document, { selection: new vscode.Range(at, at), preview: false });
    await vscode.commands.executeCommand('editor.action.revealDefinition');
    const editor = await eventually(async () => vscode.window.activeTextEditor,
        active => active?.document.uri.path.endsWith(`/${source}`) === true, `Go to Definition opens ${source}`);
    assert.ok(editor);
    return editor;
}
