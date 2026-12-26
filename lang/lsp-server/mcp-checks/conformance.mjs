// Checks the MCP server's protocol layer with MCP's own conformance suite, as package-lock.json pins it: every scenario
// that the 2026-07-28 revision requires of a server, but for those in conformance-baseline.yml, which must fail, so that
// the file says what the layer lacks. The suite tests over HTTP and calls tools, resources and prompts by names of its
// own, so it runs against ConformanceServer, which serves those on the same layer as the real server.
//
// lsp-server's mcpConformanceTest runs it as `node conformance.mjs <java> <class path> <folder>`: each scenario's checks
// go to the folder, and what the suite printed to its suite.log.

import { spawn, spawnSync } from "node:child_process";
import { mkdirSync, readFileSync, rmSync, writeFileSync } from "node:fs";
import { dirname, join } from "node:path";
import { createInterface } from "node:readline";
import { fileURLToPath } from "node:url";

const [java, classPath, folder] = process.argv.slice(2);
const here = dirname(fileURLToPath(import.meta.url));
const suite = join(here, "node_modules", "@modelcontextprotocol", "conformance");
const cli = join(suite, JSON.parse(readFileSync(join(suite, "package.json"), "utf8")).bin.conformance);
// a bound for a hung suite only, never reached otherwise: all of it takes seconds, and it bounds each scenario itself
const HUNG = 5 * 60 * 1000;

rmSync(folder, { recursive: true, force: true });
mkdirSync(folder, { recursive: true });

const server = spawn(java, ["-cp", classPath, "org.xvm.lsp.mcp.ConformanceServerKt"], { stdio: ["ignore", "pipe", "inherit"] });
try {
    const url = await new Promise((resolve, reject) => {
        createInterface({ input: server.stdout }).once("line", resolve);
        server.once("error", reject);
        server.once("exit", (code) => reject(new Error(`the server ended with ${code} before it gave its endpoint`)));
    });
    const baseline = join(here, "conformance-baseline.yml");
    const args = ["server", "--url", url, "--requirements", "2026-07-28", "--expected-failures", baseline, "-o", folder];
    const run = spawnSync(process.execPath, [cli, ...args], { encoding: "utf8", timeout: HUNG });
    writeFileSync(join(folder, "suite.log"), `${run.stdout}\n${run.stderr}`);
    console.log(run.stdout.slice(Math.max(0, run.stdout.indexOf("=== SUMMARY ==="))));
    if (run.error || run.status !== 0) {
        console.error(`${run.error?.message ?? `exit code ${run.status}`}\n${run.stderr}`);
        process.exitCode = 1;
    }
} finally {
    server.kill();
}
