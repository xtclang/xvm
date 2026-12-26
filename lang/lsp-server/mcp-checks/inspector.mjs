// Checks the packaged MCP server with a client that is not ours, the MCP Inspector's CLI as package-lock.json pins it,
// in each protocol era the Inspector speaks: legacy (the 2025-11-25 handshake), auto (it probes with server/discover
// and falls back to the handshake), and modern (2026-07-28). In each era:
//
// - tools/list, with --strict, which fails on a tool schema that clients cannot all read: every tool has a name and an
//   object schema;
// - tools/call of xtc_docs with an argument: an answer, which carries the server's name in _meta in the modern era
//   only, and so says which era the Inspector got;
// - tools/call of xtc_search without its argument: an error result, as MCP has a tool report a call it refuses;
// - resources/read of a diagnostic code: its message, by a URI of the template that the server gives.
//
// None of these calls waits for the language server, so each answers as soon as the server has started.
//
// lsp-server's mcpInspectorTest runs it as `node inspector.mjs <java> <server jar> <folder>`: the server runs over an empty
// workspace in the folder, with its home and so its logs there too, and the folder's report.txt gets what was checked.

import { spawnSync } from "node:child_process";
import { mkdirSync, readFileSync, rmSync, writeFileSync } from "node:fs";
import { dirname, join } from "node:path";
import { fileURLToPath } from "node:url";

const [java, jar, folder] = process.argv.slice(2);
const inspector = join(dirname(fileURLToPath(import.meta.url)), "node_modules", "@modelcontextprotocol", "inspector");
const cli = join(inspector, JSON.parse(readFileSync(join(inspector, "package.json"), "utf8")).bin.inspector);
const workspace = join(folder, "workspace");
// every tool group on, so that --strict reads every tool's schema
const server = [java, `-Duser.home=${folder}`, "-Xmx1g", "-jar", jar, "--mcp", "--tools=explore,project,debug", workspace];
const SERVER_INFO = "io.modelcontextprotocol/serverInfo";
// a bound for a hung client or server only, never reached otherwise: each call answers in about a second
const HUNG = 5 * 60 * 1000;

rmSync(folder, { recursive: true, force: true });
mkdirSync(workspace, { recursive: true });

// what the Inspector's CLI printed for one request in one era, or why it has no answer
function inspect(era, request) {
    const run = spawnSync(process.execPath, [cli, "--cli", "--protocol-era", era, ...request, ...server], {
        encoding: "utf8",
        timeout: HUNG,
    });
    const said = `${era} ${request.join(" ")}`;
    if (run.error) {
        throw new Error(`${said}: ${run.error.message}\n${run.stderr}`);
    }
    try {
        return { status: run.status, answer: JSON.parse(run.stdout), said, stderr: run.stderr };
    } catch {
        throw new Error(`${said}: exit code ${run.status}, and its output is not JSON:\n${run.stdout}\n${run.stderr}`);
    }
}

function text(answer) {
    return answer.content?.[0]?.text ?? "";
}

const checks = {
    list: (era) => {
        const { status, answer, said, stderr } = inspect(era, ["--method", "tools/list", "--strict"]);
        const tools = answer.tools ?? [];
        const unread = tools.filter((tool) => !tool.name || tool.inputSchema?.type !== "object").map((tool) => tool.name);
        if (status !== 0 || tools.length === 0 || unread.length > 0) {
            throw new Error(`${said}: exit code ${status}, ${tools.length} tools, unreadable: ${unread}\n${stderr}`);
        }
        return `${tools.length} tools: ${tools.map((tool) => tool.name).join(", ")}`;
    },
    answer: (era) => {
        const request = ["--method", "tools/call", "--tool-name", "xtc_docs", "--tool-args-json", '{"code": "COMPILER-01"}'];
        const { status, answer, said, stderr } = inspect(era, request);
        const named = answer._meta?.[SERVER_INFO]?.name;
        const expected = era === "legacy" ? undefined : "ecstasy";
        if (status !== 0 || answer.isError || !text(answer).startsWith("COMPILER-01:") || named !== expected) {
            throw new Error(`${said}: exit code ${status}, server ${named}, not ${expected}:\n${JSON.stringify(answer)}\n${stderr}`);
        }
        return `xtc_docs answered, ${named ? `as ${named}, in the modern era` : "in the legacy era"}`;
    },
    refusal: (era) => {
        const { status, answer, said, stderr } = inspect(era, ["--method", "tools/call", "--tool-name", "xtc_search"]);
        if (status === 0 || answer.isError !== true || text(answer) !== "`query` is missing") {
            throw new Error(`${said}: exit code ${status}, not an error result:\n${JSON.stringify(answer)}\n${stderr}`);
        }
        return `xtc_search without its query: the error result "${text(answer)}"`;
    },
    resource: (era) => {
        const { status, answer, said, stderr } = inspect(era, ["--method", "resources/read", "--uri", "xtc://code/COMPILER-01"]);
        const read = answer.contents?.[0]?.text ?? "";
        if (status !== 0 || !read.startsWith("COMPILER-01:")) {
            throw new Error(`${said}: exit code ${status}, not the code's message:\n${JSON.stringify(answer)}\n${stderr}`);
        }
        return "xtc://code/COMPILER-01 read";
    },
};

const failures = [];
const report = ["legacy", "auto", "modern"].flatMap((era) =>
    Object.entries(checks).map(([name, check]) => {
        try {
            return `${era} ${name}: ${check(era)}`;
        } catch (failure) {
            failures.push(failure.message);
            return `${era} ${name}: FAILED`;
        }
    }),
);
writeFileSync(join(folder, "report.txt"), `${report.join("\n")}\n`);
console.log(report.join("\n"));
if (failures.length > 0) {
    console.error(`\n${failures.join("\n\n")}`);
    process.exit(1);
}
