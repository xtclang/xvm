// Writes package.json's declarations of the language server's tools for coding agents, contributes.languageModelTools and
// the groups that xtc.agents.toolGroups turns on, from the definitions that the server's build writes, as VS Code reads
// both before any server runs:
//
//     node agent-tools.cjs <agent-tools.json> <package.json> [--check]
//
// With --check it writes nothing, and fails when they differ.

const fs = require('node:fs');

const [definitionsFile, manifestFile, check] = process.argv.slice(2);
const definitions = JSON.parse(fs.readFileSync(definitionsFile, 'utf8'));
const manifest = fs.readFileSync(manifestFile, 'utf8');

const declared = (tool, group) => ({
    name: tool.name,
    displayName: tool.title,
    userDescription: tool.description.split(/(?<=\.)\s/)[0],
    modelDescription: tool.description,
    toolReferenceName: tool.name,
    canBeReferencedInPrompt: true,
    tags: ['ecstasy', ...(tool.annotations.readOnlyHint ? ['read-only'] : []), ...(group ? [`group:${group}`] : [])],
    ...(group ? { when: `config.xtc.agents.toolGroups =~ /"${group}"/` } : {}),
    inputSchema: tool.inputSchema,
});
const tools = [
    ...definitions.tools.map(tool => declared(tool)),
    ...definitions.groups.flatMap(group => group.tools.map(tool => declared(tool, group.name))),
];

const groups = {
    type: 'string',
    enum: definitions.groups.map(group => group.name),
    enumDescriptions: definitions.groups.map(({ gist }) => gist[0].toUpperCase() + gist.slice(1)),
};

// the rest of the manifest stays as it is written: only the lines of a member's value are replaced
const replaced = (text, member, value) => {
    const [, before, indent] = member.exec(text) ?? (() => { throw new Error(`${manifestFile} has no ${member}`); })();
    return text.replace(member, () => before + JSON.stringify(value, null, 4).replace(/\n/g, `\n${indent}`));
};
const updated = [
    [/^(( {8})"languageModelTools": )\[(?:\]|\n[\s\S]*?\n {8}\])/m, tools],
    [/("xtc\.agents\.toolGroups": \{\n[^{]*?\n( {24})"items": )\{\n[\s\S]*?\n {24}\}/, groups],
    [/("xtc\.agents\.toolGroups": \{\n[\s\S]*?\n( {24})"default": )\[[^\]]*\]/, definitions.groups.filter(group => group.on).map(group => group.name)],
].reduce((text, [member, value]) => replaced(text, member, value), manifest);
if (updated !== manifest) {
    if (check === '--check') {
        console.error(`${manifestFile} does not declare the language server's tools as they are now.`
            + ' Run ./gradlew :lang:vscode-extension:updateAgentTools -PincludeBuildLang=true -PincludeBuildAttachLang=true');
        process.exit(1);
    }
    fs.writeFileSync(manifestFile, updated);
}
