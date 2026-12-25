# MCP specification and ecosystem: external research for full MCP support in Ecstasy

Researched 2026-12-24. Every claim cites a URL. **[unverified]** marks anything I could not confirm
from a primary source. "Modern" means the 2026-07-28 revision and later; "legacy" means 2025-11-25 and
earlier (the spec's own terms, see 1.4).

---

## 0. Key findings

1. **The current revision is 2026-07-28, and it is a breaking redesign.** MCP is now stateless: the
   `initialize` handshake, `Mcp-Session-Id`, `ping`, `logging/setLevel`, the HTTP GET stream and SSE
   resumability are gone. Every request carries its version and client capabilities in `_meta`. Servers
   MUST implement `server/discover`. Server-to-client requests are replaced by Multi Round-Trip Requests
   (MRTR) ([changelog](https://modelcontextprotocol.io/specification/2026-07-28/changelog)).
2. **Roots, Sampling and Logging are deprecated** (they keep working for at least 12 months). HTTP+SSE
   is formally deprecated. Tasks moved out of core into the `io.modelcontextprotocol/tasks` extension
   ([changelog](https://modelcontextprotocol.io/specification/2026-07-28/changelog),
   [blog](https://blog.modelcontextprotocol.io/posts/2026-07-28/)).
3. **The ecosystem is mid-migration.** Claude Code probes for 2026-07-28 and falls back to the legacy
   handshake ([Claude Code MCP docs](https://code.claude.com/docs/en/mcp)). The Inspector defaults to
   legacy ([protocol eras](https://modelcontextprotocol.io/docs/2026-07-28/tools/inspector/protocol-eras)).
   The TS SDK v2 server is dual-era by default
   ([TS protocol versions](https://ts.sdk.modelcontextprotocol.io/v2/protocol-versions)). A new server
   should therefore be **dual-era**.
4. **JVM SDKs:**
   - The Java SDK is Tier 2. v2.2.0 (2026-11-16) added a separate "modern" 2026-07-28 server and
     client next to the unchanged legacy ones
     ([release](https://github.com/modelcontextprotocol/java-sdk/releases/tag/v2.2.0)).
   - The Kotlin SDK is Tier 3. 0.17.0 (2026-12-22) serves both eras, but MRTR and other features are
     not yet on its modern path
     ([release](https://github.com/modelcontextprotocol/kotlin-sdk/releases/tag/0.17.0),
     [SDK page](https://modelcontextprotocol.io/docs/sdk)).
5. **There is an official conformance suite** with a frozen requirement set for 2026-07-28: 37 server
   scenarios and 32 client scenarios
   ([requirements/2026-07-28.yaml](https://github.com/modelcontextprotocol/conformance/blob/main/requirements/2026-07-28.yaml)).
   Its server runner is HTTP-only (`--url`).
6. **Hosts agree on tools and differ on everything else.**
   - VS Code's Copilot harness supports tools, elicitation and sampling with approval. It does not
     expose prompts, and resources only reach MCP Apps
     ([VS Code MCP guide](https://code.visualstudio.com/api/extension-guides/ai/mcp)).
   - Claude Code supports tools, resources (@-mentions), prompts (as commands), elicitation, tasks,
     list_changed and skills ([Claude Code MCP docs](https://code.claude.com/docs/en/mcp)).
7. **Code-intelligence prior art converges on a small set of symbol-level tools.** gopls ships 8 default
   tools and disabled others for token cost and error-proneness
   ([gopls mcp.go](https://github.com/golang/tools/blob/master/gopls/internal/mcp/mcp.go)). Serena v2
   collapses dozens of tools into one REPL tool
   ([Serena tools](https://oraios.github.io/serena/01-about/035_tools.html)). JetBrains hides tools
   behind a router ([IDEA MCP server](https://www.jetbrains.com/help/idea/2026.3/mcp-server.html)).
8. **Claude Code can consume a language server directly (LSP plugins, not MCP).** That gives
   diagnostics after edits, plus definition, references, hover, symbols, implementations and call
   hierarchy, for the cost of a `.lsp.json`
   ([plugins reference](https://code.claude.com/docs/en/plugins-reference),
   [code intelligence](https://code.claude.com/docs/en/plugins/code-intelligence)).

---

## 1. The MCP specification

### 1.1 Revisions and dates

| Revision | Status | Notes |
|---|---|---|
| 2024-11-05 | Final | Original; HTTP+SSE transport |
| 2025-03-26 | Final | Streamable HTTP introduced; HTTP+SSE deprecated |
| 2025-06-18 | Final | `MCP-Protocol-Version` header, structured tool output, elicitation (form) |
| 2025-11-25 | Final | Last "legacy" (handshake) revision; URL-mode elicitation; experimental tasks |
| **2026-07-28** | **Current** | Stateless core; released 2026-07-28 |
| 2027-03-30 | Next (target) | First release on the new six-month cadence |

Sources:
- The current version is 2026-07-28, and versions are dated by the last backwards-incompatible change
  ([versioning](https://modelcontextprotocol.io/specification/versioning)).
- Release post dated 2026-07-28 ([blog](https://blog.modelcontextprotocol.io/posts/2026-07-28/)).
- The next release targets March 30, 2027, replacing an earlier December 2026 target
  ([roadmap](https://modelcontextprotocol.io/development/roadmap), last updated 2026-11-16).
- Releases fall on the last Tuesday of March and September, each with an 8-month cycle, soft freeze
  2.5 months before and hard freeze 1 month before. Tier 1 SDK betas come 1.5 months before release
  ([release cycle](https://modelcontextprotocol.io/community/release-cycle),
  [SEP-3398](https://modelcontextprotocol.io/seps/3398-release-cycle-updates)).
- The earlier rows reflect my background knowledge of the per-revision changelogs. I did not re-fetch
  each changelog **[unverified detail]**. The 2025-03-26 and 2025-11-25 facts are confirmed in the
  [2026-07-28 changelog](https://modelcontextprotocol.io/specification/2026-07-28/changelog) and the
  [Streamable HTTP page](https://modelcontextprotocol.io/specification/2026-07-28/basic/transports/streamable-http).

### 1.2 What 2026-07-28 changed

From the [changelog](https://modelcontextprotocol.io/specification/2026-07-28/changelog):

| Change | SEP | Effect |
|---|---|---|
| Sessions and `Mcp-Session-Id` removed; list results no longer vary per connection | 2567 | State across calls goes in explicit server-minted handles passed as tool arguments |
| `initialize`/`initialized` removed; `_meta` carries `protocolVersion`, `clientCapabilities`, `clientInfo` on every request; `serverInfo` on every result | 2575 | Each request stands alone |
| `server/discover` added; servers MUST implement it | 2575 | Optional up-front probe; also the stdio era probe |
| `subscriptions/listen` replaces the HTTP GET stream and `resources/subscribe`/`unsubscribe` | 2575 | One long-lived response stream per subscription |
| `ping`, `logging/setLevel`, `notifications/roots/list_changed` removed; log level per request via `_meta` | 2575 | — |
| Tasks moved to the `io.modelcontextprotocol/tasks` extension; poll via `tasks/get`, input via `tasks/update`, no `tasks/list` | 2663 | — |
| MRTR: servers return `InputRequiredResult` and the client retries with `inputResponses` | 2322 | Replaces server-initiated `roots/list`, `sampling/createMessage`, `elicitation/create` |
| Every result carries `resultType` (`"complete"` or `"input_required"`) | 2322 | Absent means `"complete"` from legacy servers |
| SSE resumability (`Last-Event-ID`, event IDs) removed | 2575 | A broken stream loses the request; the client re-issues it |

**Minor changes:** an `extensions` capability field; OpenTelemetry `traceparent`/`tracestate`/`baggage`
in `_meta` (SEP-414); deterministic `tools/list` order; required `Mcp-Method`/`Mcp-Name` headers plus
`x-mcp-header` parameter mirroring (SEP-2243); required `ttlMs`/`cacheScope` caching hints (SEP-2549);
resource-not-found moves from `-32002` to `-32602` (SEP-2164); RFC 9207 `iss` validation (SEP-2468);
`application_type` in DCR (SEP-837); issuer-bound client credentials (SEP-2352); any JSON Schema
2020-12 keyword in input/output schemas and any JSON value as `structuredContent` (SEP-2106); the
URL-elicitation completion notification removed; an error-code allocation policy (`-32020..-32099`
reserved for the spec).

**Deprecated:** Roots, Sampling and Logging (SEP-2577); HTTP+SSE (SEP-2596); the `includeContext`
values `thisServer`/`allServers`; Dynamic Client Registration, in favor of Client ID Metadata Documents
(PR #2858). The changelog URL above covers all of these.

### 1.3 Base protocol

All from the [base protocol overview](https://modelcontextprotocol.io/specification/2026-07-28/basic/index)
unless noted.

- **JSON-RPC 2.0.** Request IDs are string or integer, never `null`, and unique among the sender's
  outstanding requests. Results MUST include `resultType`; an unrecognized one is invalid.
  Notifications have no ID and get no response.
- **Error codes.** Standard JSON-RPC codes for general failures. `-32000..-32019` are legacy (new code
  SHOULD NOT use them). `-32020..-32099` are spec-reserved: `-32020` HeaderMismatch, `-32021`
  MissingRequiredClientCapability, `-32022` UnsupportedProtocolVersion. `-32002` (old
  resource-not-found) and `-32042` (URL elicitation required, 2025-11-25 only) MUST NOT be emitted.
- **Statelessness (normative).** Servers MUST NOT rely on prior requests on the same connection for
  capabilities, version or identity; cross-request state MUST be referenced by an explicit identifier.
  A stdio process "is not a conversation or session", and clients may interleave unrelated requests.
- **`_meta` envelope.** Required per request: `io.modelcontextprotocol/protocolVersion` and
  `io.modelcontextprotocol/clientCapabilities`. Optional: `clientInfo`, `logLevel`, `progressToken`.
  A missing required field is `-32602` (HTTP 400). Servers SHOULD put
  `io.modelcontextprotocol/serverInfo` in every result's `_meta`. Prefixes whose second label is
  `modelcontextprotocol` or `mcp` are reserved.
- **Capabilities are per request.** A server needing an undeclared client capability returns `-32021`,
  with `data.requiredCapabilities`.
- **JSON Schema.** The default dialect is 2020-12 (MUST support). Implementations MUST NOT
  auto-dereference network `$ref`s and SHOULD bound composition-keyword cost (DoS).
- **Icons.** Optional `icons` on Implementation, Tool, Prompt and Resource. Clients MUST support PNG and
  JPEG, and SHOULD support SVG and WebP, with strict URI and MIME safety rules.
- **Required components.** "All implementations MUST support the base protocol, versioning, and the
  message patterns. Other components MAY be implemented."

### 1.4 Version negotiation and dual-era compatibility

From [Versioning and Compatibility](https://modelcontextprotocol.io/specification/2026-07-28/basic/versioning)
unless noted.

- **Negotiation.**
  - There is no handshake. An unsupported version gets `UnsupportedProtocolVersionError` (`-32022`),
    with `data.supported` and `data.requested`, and the client retries.
  - Servers MUST implement `server/discover`, which returns `supportedVersions`, `capabilities`,
    optional `instructions`, `serverInfo` in `_meta`, and the caching fields
    ([discover](https://modelcontextprotocol.io/specification/2026-07-28/server/discover)).
- **Terminology.** "Modern" is 2026-07-28 and later; "legacy" is 2025-11-25 and earlier; "dual-era"
  means both.
- **Era detection.**
  - On stdio, the client probes with `server/discover` and falls back on any non-modern error.
  - On HTTP, the client tries a modern request and inspects the body of a 400.
  - Clients SHOULD cache the result per process or origin.
  - Modern-only servers SHOULD name their supported versions in the error they return to `initialize`,
    because legacy clients cannot fall forward.
  - A dual-era server picks per request: modern `_meta` is served statelessly, while `initialize`
    selects legacy semantics scoped to the process or session. It MAY serve both concurrently.
- **Practical guidance from the TS SDK.**
  - Its servers serve both eras by default.
  - Its clients default to legacy with no probe.
  - It warns: "Do not default a spawn-per-invocation CLI tool to `'auto'`", because a silent legacy
    stdio server stalls the probe.
  - Source: [TS protocol versions](https://ts.sdk.modelcontextprotocol.io/v2/protocol-versions).
- **Extensions** are negotiated in `capabilities.extensions`, a map from identifier to settings. If one
  side lacks an extension, the other MUST fall back to core behavior or reject.

### 1.5 Message patterns

From [patterns overview](https://modelcontextprotocol.io/specification/2026-07-28/basic/patterns).
"Servers MUST NOT initiate JSON-RPC requests."

1. **Request/response.** The server MAY send request-scoped notifications before the response:
   `notifications/progress`, and `notifications/message` only if the request set `logLevel`.
2. **MRTR** ([MRTR](https://modelcontextprotocol.io/specification/2026-07-28/basic/patterns/mrtr)).
   - Allowed only on `tools/call`, `resources/read` and `prompts/get`.
   - The server returns `resultType: "input_required"`, with `inputRequests` (a map from key to an
     `elicitation/create`, `sampling/createMessage` or `roots/list` request) and/or an opaque
     `requestState`.
   - The client retries with a new JSON-RPC id, `inputResponses`, and the echoed `requestState`.
   - Servers MUST treat `requestState` as attacker-controlled and MUST integrity-protect it (HMAC or
     AEAD) if it affects authorization or logic.
   - They SHOULD bind it to the principal, a TTL and the originating request.
   - They MUST NOT request inputs for capabilities the client did not declare.
3. **Subscribe/notify** ([subscriptions](https://modelcontextprotocol.io/specification/2026-07-28/basic/patterns/subscriptions)).
   - `subscriptions/listen` carries a filter: `toolsListChanged`, `promptsListChanged`,
     `resourcesListChanged`, and `resourceSubscriptions: string[]`.
   - The server MUST first send `notifications/subscriptions/acknowledged`.
   - Every notification carries `io.modelcontextprotocol/subscriptionId`, which equals the listen
     request's id.
   - The stream ends on client cancel, graceful server completion, or transport loss.
   - On stdio, the client MUST re-send after reconnecting.

### 1.6 Utilities

- **Cancellation** ([cancellation](https://modelcontextprotocol.io/specification/2026-07-28/basic/patterns/cancellation)).
  On HTTP, closing the SSE response stream is the cancel signal; on stdio the client MUST send
  `notifications/cancelled`. Servers send `notifications/cancelled` only to tear down a
  `subscriptions/listen`. Both sides SHOULD use timeouts; SDKs SHOULD allow per-request timeouts and
  SHOULD enforce a maximum even while progress arrives.
- **Progress** ([progress](https://modelcontextprotocol.io/specification/2026-07-28/basic/patterns/progress)).
  Opt in with `_meta.progressToken`. `progress` MUST increase; `total` and `message` are optional, and
  values may be floats. Senders SHOULD rate-limit.
- **Pagination** ([pagination](https://modelcontextprotocol.io/specification/2026-07-28/server/utilities/pagination)).
  Opaque cursors with server-chosen page size, on the list operations including
  `resources/templates/list`. An invalid cursor gets `-32602`.
- **Caching** ([caching](https://modelcontextprotocol.io/specification/2026-07-28/server/utilities/caching)).
  Servers MUST include `ttlMs` (at least 0) and `cacheScope` (`public` or `private`) on
  `server/discover`, the `*/list` methods, `resources/templates/list` and `resources/read`. Retries
  carrying `inputResponses` or `requestState` MUST NOT be cached.
- **Logging** ([logging](https://modelcontextprotocol.io/specification/2026-07-28/server/utilities/logging)).
  Deprecated; level is set per request in `_meta`. The suggested migration is stderr (stdio) or
  OpenTelemetry ([changelog](https://modelcontextprotocol.io/specification/2026-07-28/changelog)).
- **Completion** ([completion](https://modelcontextprotocol.io/specification/2026-07-28/server/utilities/completion)).
  `completion/complete` for prompt arguments and resource-template variables (`ref/prompt`,
  `ref/resource`), with `context.arguments` for earlier values; requires the `completions` capability.
- **`ping`** is removed in 2026-07-28. It still exists in legacy.

### 1.7 Long-running operations: the Tasks extension

From [Tasks overview](https://modelcontextprotocol.io/extensions/tasks/overview),
[SEP-2663](https://modelcontextprotocol.io/seps/2663-tasks-extension) and
[extensions overview](https://modelcontextprotocol.io/extensions/overview).

- **Status.** The extension is `io.modelcontextprotocol/tasks`, at stage "Beta, to Core". Its spec lives
  in [ext-tasks](https://github.com/modelcontextprotocol/ext-tasks).
- **Flow.**
  1. The client declares the extension per request, and the server advertises it in `server/discover`.
  2. The server may answer a supported request with `resultType: "task"`, carrying `taskId`, status,
     TTL and a poll interval. The server decides per request.
  3. The client polls `tasks/get`.
  4. Status `input_required` carries `inputRequests`, which the client answers via `tasks/update`.
  5. Terminal states carry the original result or error.
  6. `tasks/cancel` is cooperative.
- **Statuses:** `working`, `input_required`, `completed`, `failed`, `cancelled`.
- **Host support.** Claude Code turns tool calls into MCP tasks on 2026-07-28 connections. The server
  MUST answer with a task only when the request carries the extension
  ([Claude Code MCP docs](https://code.claude.com/docs/en/mcp)).
- **Conformance.** Task scenarios are `not_scored` (extension) in the 2026-07-28 requirement set
  ([requirements](https://github.com/modelcontextprotocol/conformance/blob/main/requirements/2026-07-28.yaml)).

### 1.8 Server features

**Tools** ([tools](https://modelcontextprotocol.io/specification/2026-07-28/server/tools)):
- **Capability and listing.** Capability `tools` (with `listChanged`). `tools/list` is paginated and
  cacheable, with deterministic order (SHOULD). The tool set MAY vary by the authorization on the
  request.
- **Tool definition.** Fields: `name`, `title`, `description`, `icons`, `inputSchema`, `outputSchema`,
  `annotations`. `inputSchema` is a JSON Schema object, never null; for no parameters
  `{"type":"object","additionalProperties":false}` is recommended. Names SHOULD be 1–128 chars of
  `[A-Za-z0-9_.-]`, unique per server; aggregators SHOULD disambiguate, e.g. with a server prefix.
- **Annotations.** `title`, `readOnlyHint` (default false), `destructiveHint` (default true),
  `idempotentHint` (default false), `openWorldHint`. They are hints: clients MUST treat them as
  untrusted unless the server is trusted
  ([schema](https://modelcontextprotocol.io/specification/2026-07-28/schema)).
- **Results.** `content[]` holds text, image, audio, `resource_link` or embedded-resource blocks, each
  with optional audience/priority/lastModified annotations. `structuredContent` is any JSON value; it
  MUST conform to `outputSchema` if one is given, and SHOULD also be serialized in a TextContent block
  for backward compatibility.
- **Errors.** Protocol errors (unknown tool, malformed request) are JSON-RPC errors. Execution errors
  come back as a result with `isError: true`, as actionable text so the model can self-correct.
- **`x-mcp-header`.** A primitive, statically reachable parameter can be mirrored into an
  `Mcp-Param-{Name}` HTTP header. HTTP clients MUST support it and MUST drop invalid tools.
- **Stateful tools (non-normative).** Return an opaque handle from a creating tool and accept it on
  later calls. Authorize against the handle each call, state its lifetime in the description, and
  return a tool error on expiry.

**Resources** ([resources](https://modelcontextprotocol.io/specification/2026-07-28/server/resources)):
- Capability `resources`, with optional `subscribe` and `listChanged`.
- Methods: `resources/list`, `resources/read` (cacheable; MAY return `InputRequiredResult`) and
  `resources/templates/list`. Templates are RFC 6570 URI templates whose variables can be completed.
- Updates go through `subscriptions/listen` with `resourceSubscriptions`.
- Unknown resource returns `-32602`.

**Prompts** ([prompts](https://modelcontextprotocol.io/specification/2026-07-28/server/prompts)):
- `prompts/list` and `prompts/get`, with arguments and a completion API.
- Messages can contain text, image, audio, resource links and embedded resources.
- `prompts/get` MAY return `InputRequiredResult`.

### 1.9 Client features

- **Elicitation** ([elicitation](https://modelcontextprotocol.io/specification/2026-07-28/client/elicitation)).
  Active, not deprecated; in 2026-07-28 it is delivered only via MRTR `inputRequests`. Form mode is a
  flat object schema of primitive types and enums, with defaults. URL mode is for sensitive
  out-of-band flows: servers MUST use it for credentials and MUST NOT use form mode for sensitive data.
  An empty `elicitation` capability means form only.
- **Roots** ([roots](https://modelcontextprotocol.io/specification/2026-07-28/client/roots)).
  Deprecated; pass directories or files via tool parameters, resource URIs or server configuration
  instead ([changelog](https://modelcontextprotocol.io/specification/2026-07-28/changelog)).
- **Sampling** ([sampling](https://modelcontextprotocol.io/specification/2026-07-28/client/sampling)).
  Deprecated; integrate with LLM provider APIs directly instead.

### 1.10 Transports

**stdio** ([stdio](https://modelcontextprotocol.io/specification/2026-07-28/basic/transports/stdio)):
- **Framing.** Newline-delimited JSON-RPC with no embedded newlines.
- **Streams.** stdout carries only valid MCP messages. stderr is free for logs, and clients SHOULD NOT
  treat it as an error signal.
- **Direction.** The server MUST NOT write requests. All responses and notifications share one channel.
- **Cancellation.** It is `notifications/cancelled`, and the server MUST NOT send more for that request.
- **Shutdown.** The client closes stdin, waits, then SIGTERM, then SIGKILL. Servers SHOULD exit on
  stdin EOF.
- **Reuse.** The same framing is recommended over Unix sockets or TCP.
- **Era detection.** Probe with `server/discover`.

**Streamable HTTP** ([streamable-http](https://modelcontextprotocol.io/specification/2026-07-28/basic/transports/streamable-http)):
- **Endpoint.** One POST endpoint, one JSON-RPC message per POST. `Accept` must list both
  `application/json` and `text/event-stream`.
- **Responses.** A notification gets `202 Accepted`. A request gets either one JSON response or an
  SSE stream (request-scoped notifications, then the response); the server chooses per request. No
  server requests on any stream (MRTR instead).
- **Long-lived streams.** `subscriptions/listen` is the only long-lived stream. Send
  `X-Accel-Buffering: no`, and use SSE comment keep-alives (`:`).
- **Cancellation.** A client disconnect MUST be treated as cancellation.
- **Headers.** `MCP-Protocol-Version` is required and MUST match `_meta`. `Mcp-Method` is required on
  all requests; `Mcp-Name` on `tools/call`, `resources/read` and `prompts/get`. Non-ASCII values use
  Base64 sentinel encoding (`=?base64?...?=`). A header/body mismatch gets 400 with `-32020`, an
  unsupported version 400 with `-32022`, an unknown method 404 with `-32601`.
- **Security.** Validate `Origin` (403 if invalid) against DNS rebinding, bind to localhost when local,
  and authenticate.
- **What is gone.** No sessions, no GET endpoint, no resumability ("Resumable SSE streams via
  `Last-Event-ID` are not supported").

**Legacy Streamable HTTP** (2025-11-25), needed for dual-era HTTP servers
([2025-11-25 transports](https://modelcontextprotocol.io/specification/2025-11-25/basic/transports)):
- **Methods.** POST and GET. GET opens a server-initiated SSE stream, or returns 405.
- **Sessions.** `MCP-Session-Id` is issued at initialize and MUST be echoed by the client. The server
  returns 400 if it is missing and 404 for an expired session, after which the client MUST
  re-initialize. The client SHOULD DELETE to end a session.
- **Resumability.** Optional: SSE event IDs, then GET with `Last-Event-ID`, with a `retry` field before
  the server closes.
- **Server-to-client.** Server requests travel on SSE streams, and the client POSTs its responses.

**HTTP+SSE** (2024-11-05) has been deprecated since 2025-03-26. It is now Deprecated under the lifecycle
policy, with a one-year off-ramp
([changelog](https://modelcontextprotocol.io/specification/2026-07-28/changelog),
[blog](https://blog.modelcontextprotocol.io/posts/2026-07-28/)).

### 1.11 Authorization

From the [authorization spec](https://modelcontextprotocol.io/specification/2026-07-28/basic/authorization).

- **Optional.** Authorization is OPTIONAL. HTTP implementations SHOULD conform. **stdio
  implementations SHOULD NOT follow it and should take credentials from the environment**
  ([base overview](https://modelcontextprotocol.io/specification/2026-07-28/basic/index)).
- **When used.** OAuth 2.1. The server MUST publish Protected Resource Metadata (RFC 9728), and clients
  MUST use it to find the authorization server, which provides RFC 8414 or OIDC discovery. PKCE and the
  `resource` parameter (RFC 8707) are used. 401 responses carry `WWW-Authenticate` with
  `resource_metadata` and `scope` (supporting step-up). Clients validate `iss` (RFC 9207). Client ID
  Metadata Documents are preferred; DCR is deprecated.
- **Local stdio server.** Needs no OAuth. A local HTTP server needs the Origin and localhost rules
  (1.10).
- **Threat model.** The MCP guide covers poisoned tool catalogs, credential isolation and
  containerization ([local server security](https://modelcontextprotocol.io/docs/2026-07-28/tutorials/security/local-server-security)).
- **Extensions.** OAuth Client Credentials and Enterprise-Managed Authorization (both Stable)
  ([extensions overview](https://modelcontextprotocol.io/extensions/overview)).

### 1.12 Required vs optional, summarized

| Area | Server obligation (2026-07-28) |
|---|---|
| JSON-RPC base, `_meta` envelope, `resultType`, error codes | MUST |
| `server/discover` | MUST |
| Message patterns (request/response, MRTR, subscribe/notify) | MUST support the patterns ([base](https://modelcontextprotocol.io/specification/2026-07-28/basic/index)). In practice MRTR only matters if the server needs input, and `subscriptions/listen` only if it declares `listChanged`/`subscribe` **[interpretation]** |
| Tools / resources / prompts / completion | MAY; each MUST be declared as a capability if offered |
| Caching hints on cacheable results | MUST if the operation is offered |
| Progress, cancellation | Optional to emit; cancellation SHOULD be honored |
| Logging, roots, sampling | Deprecated; new implementations should not add them |
| Authorization | Optional; HTTP SHOULD; stdio SHOULD NOT |
| Extensions (tasks, apps, skills, events) | Optional by definition; not required for any SDK tier ([SDK tiers](https://modelcontextprotocol.io/community/sdk-tiers)) |

### 1.13 Official extensions

From the [extensions overview](https://modelcontextprotocol.io/extensions/overview). Extensions move
through the stages Experimental, Beta, Stable, and may be promoted to core (SEP-3392).

| Extension | Id | Stage |
|---|---|---|
| MCP Apps (inline HTML UI) | `io.modelcontextprotocol/ui` | Stable |
| OAuth Client Credentials | `io.modelcontextprotocol/oauth-client-credentials` | Stable |
| Enterprise-Managed Authorization | `io.modelcontextprotocol/enterprise-managed-authorization` | Stable |
| Tasks | `io.modelcontextprotocol/tasks` | Beta, to Core |
| Skills over MCP (SKILL.md served as resources) | `io.modelcontextprotocol/skills` | Beta |
| Server Cards (pre-connect metadata) | — | Beta |
| Events (poll/push/webhook) | `io.modelcontextprotocol/events` | Beta |

Identifiers come from the [client matrix](https://modelcontextprotocol.io/extensions/client-matrix).
The Skills extension is described in [skills](https://modelcontextprotocol.io/extensions/skills/overview).
Claude Code consumes MCP skills and MCP events ([Claude Code MCP docs](https://code.claude.com/docs/en/mcp)).

### 1.14 Conformance test suite and SDK tiers

- **Suite.** [modelcontextprotocol/conformance](https://github.com/modelcontextprotocol/conformance),
  v0.2.0 released 2026-12-17 (GitHub releases API).
  - Run with `npx @modelcontextprotocol/conformance server --url <url>` and `client --command <cmd>`.
  - Flags: `--spec-version` (2025-03-26 … 2026-07-28) and `--requirements <revision>` for a frozen
    per-revision set.
  - Every message is also validated against the spec's JSON Schema (`wire-schema-valid`).
  - Source: [README](https://github.com/modelcontextprotocol/conformance).
- **Frozen 2026-07-28 set** ([requirements/2026-07-28.yaml](https://github.com/modelcontextprotocol/conformance/blob/main/requirements/2026-07-28.yaml)):
  - **37 server scenarios**: `server-stateless`, `completion-complete`, tools-list/call (text, image,
    audio, embedded resource, mixed, error, with-progress), `server-sse-multiple-streams`, resources
    list/read (text, binary), templates-read, `sep-2164-resource-not-found`, prompts list/get variants,
    `dns-rebinding-protection`, `caching`, and 14 `input-required-result-*` (MRTR) scenarios.
  - **32 client scenarios**, mostly auth.
  - Tasks, DPoP, client credentials and EMA are `not_scored`.
- **stdio.** The README and [SDK integration guide](https://github.com/modelcontextprotocol/conformance/blob/main/SDK_INTEGRATION.md)
  document server testing only against an HTTP URL. I found no stdio server runner
  **[unverified: may exist]**. A stdio-only Ecstasy server would need a thin HTTP front end to be scored.
- **Tiers** ([SDK tiers](https://modelcontextprotocol.io/community/sdk-tiers), SEP-1730):

  | Tier | Conformance pass rate | New spec features |
  |---|---|---|
  | Tier 1 | 100% | Before the spec release |
  | Tier 2 | 80% | Within 6 months |
  | Tier 3 | No minimum | No commitment |

  Tier 1 includes optional capabilities such as sampling and elicitation, but excludes
  experimental features and extensions.
- **Final SEPs now need conformance tests** ([SEP-2484](https://modelcontextprotocol.io/seps/2484-conformance-tests-required-for-final-seps)).

### 1.15 MCP Inspector

From the [Inspector docs](https://modelcontextprotocol.io/docs/2026-07-28/tools/inspector) and the
[repo](https://github.com/modelcontextprotocol/inspector) (v2 line; 2.20.0 released 2026-12-18).

- **Package.** One npm package with four clients: Web (React), CLI (scriptable, CI-friendly), TUI, and
  `mcpdo` (experimental persistent-connection CLI).
- **Requirements.** Node 22.23.4+, 24.22.1+ or 26.12.1+.
- **Coverage.** Connects to stdio and HTTP servers. Supports Apps, Skills and Tasks, and does load
  testing.
- **Protocol era.** Configurable per server: `legacy` (**default**, no probing), `auto`, or `modern`.
  Legacy is the default because "a `server/discover` probe stalls against silent legacy stdio servers"
  ([protocol eras](https://modelcontextprotocol.io/docs/2026-07-28/tools/inspector/protocol-eras)).
- **Example.** The CLI fits test scripts:
  `npx @modelcontextprotocol/inspector --cli <cmd> --method tools/list`.

### 1.16 Upcoming changes

From the [roadmap](https://modelcontextprotocol.io/development/roadmap) (updated 2026-11-16), targeting
2027-03-30 and beyond:

- **Agentic messaging.** Server-initiated events (channels, subscriptions, webhooks); a composition
  review of Tasks and triggers; Tasks continuing toward core.
- **Transport.** **"HTTP over stdio"**: Streamable HTTP as the single binding, possibly HTTP/2 over
  stdin/stdout for local servers. Also extended caching, standardized errors, and capability scoping
  for tool lists.
- **Security.** DPoP; agent identity and delegation (workload identity federation).
- **Primitives.** A **tool result shape redesign** to resolve `content` vs `structuredContent`
  confusion; **progressive discovery** (clients learn tools as needed); primitive annotations; file
  uploads and filesystem-like resources (range reads, hierarchical listing).
- **SDK developer experience.** An extension contract, and an experiment to generate a Tier 1 SDK and
  quickstarts from the spec and the conformance suite.
- **Deprecation clock.** At least 12 months for Roots, Sampling, Logging and HTTP+SSE. DCR "will be
  removed in a future version"
  ([blog](https://blog.modelcontextprotocol.io/posts/2026-07-28/)).

**Implication for planning:** the tool-result shape and the stdio binding may both change in 2027.
Keep the result-building and transport layers isolated.

### 1.17 Registry and distribution

- **Registry.** The official MCP Registry (`registry.modelcontextprotocol.io`, `server.json`) supports
  these package types: npm, PyPI, NuGet, Cargo, Docker/OCI and MCPB. **There is no Maven type**
  ([package types](https://modelcontextprotocol.io/registry/package-types),
  [registry WG](https://modelcontextprotocol.io/community/working-groups/registry)).
- **Ecstasy.** An Ecstasy or JVM server would be listed as an OCI image, an MCPB bundle or a remote
  server **[inference]**.

---

## 2. Official Java and Kotlin SDKs

| | Java SDK | Kotlin SDK |
|---|---|---|
| Repo | [modelcontextprotocol/java-sdk](https://github.com/modelcontextprotocol/java-sdk) ("maintained in collaboration with Spring AI") | [modelcontextprotocol/kotlin-sdk](https://github.com/modelcontextprotocol/kotlin-sdk) ("maintained in collaboration with JetBrains") |
| Tier | **Tier 2** ([SDK page](https://modelcontextprotocol.io/docs/sdk)) | **Tier 3** ([SDK page](https://modelcontextprotocol.io/docs/sdk)) |
| Latest | v2.2.1 (2026-12-10); 2.2.0 (2026-11-16). v2.1.1 and v0.18.6 shipped the same day, so older lines still get patches (GitHub releases API) | 0.17.0 (2026-12-22) |
| License | MIT ([README](https://github.com/modelcontextprotocol/java-sdk)) | README badge says Apache-2.0. The LICENSE file describes a project-wide MIT→Apache-2.0 transition, with MIT remaining for unconsented contributions ([LICENSE](https://github.com/modelcontextprotocol/kotlin-sdk/blob/main/LICENSE)) |
| Runtime | Java 17+ | JVM 11+; Kotlin Multiplatform (JVM, Native, JS, Wasm); **Kotlin 2.3 required** as of 0.17.0 |
| Spec | Legacy server/client (2025-11-25 and earlier) unchanged, plus a separate **modern** server and client in `io.modelcontextprotocol.modern` for 2026-07-28. "The modern API may still change in minor releases until 3.0" | One server serves both lifecycles per request. `LATEST_PROTOCOL_VERSION` = 2026-07-28; `LATEST_HANDSHAKE_VERSION` = 2025-11-25 |
| Dual-era | **Not in one server.** The modern server rejects `initialize` with `UnsupportedProtocolVersion`; legacy clients need the legacy server ([server-modern docs](https://github.com/modelcontextprotocol/java-sdk/blob/main/docs/server-modern.md)) | **Yes.** `mcpStatelessStreamableHttp` serves both lifecycles on one endpoint. The client has `VersionNegotiationMode.Auto`/`Pin`/`Legacy` (default Legacy) |
| Modern feature gaps | Modern client lacks sampling, roots, logging and extensions. Modern server lacks logging (deprecated) and tasks ([v2.2.0 notes](https://github.com/modelcontextprotocol/java-sdk/releases/tag/v2.2.0)). Modern server passes all 37 required 2026-07-28 server scenarios ([v2.2.0-M1 notes](https://github.com/modelcontextprotocol/java-sdk/releases/tag/v2.2.0-M1)) | "Not on 2026-07-28 yet: sampling, elicitation, roots, resource subscriptions, `ping`, `logging/setLevel` and tasks." On a modern connection these fail with `-32601`. So **no MRTR on the modern path yet** ([0.17.0 notes](https://github.com/modelcontextprotocol/kotlin-sdk/releases/tag/0.17.0)) |
| Transports | Modern: Jakarta Servlet `HttpServletMcpTransport` (POST only) and `StdioMcpTransport`; client: JDK `HttpClient` and stdio. Spring WebMVC/WebFlux transports live in Spring AI 2.0+ | stdio, Streamable HTTP (Ktor `mcpStreamableHttp`, `mcpStatelessStreamableHttp`), legacy SSE, WebSocket, in-memory `ChannelTransport` ([README](https://github.com/modelcontextprotocol/kotlin-sdk)) |
| Concurrency | Reactive Streams API backed by Project Reactor, with a sync facade ([README](https://github.com/modelcontextprotocol/java-sdk)). Modern server: sync and async repositories can be mixed. On the Servlet transport sync code runs on the container thread; otherwise on Reactor `boundedElastic`. The stdio transport handles requests concurrently, with cancellation and a single writer, on daemon threads, and drops messages over 16M chars ([server-modern docs](https://github.com/modelcontextprotocol/java-sdk/blob/main/docs/server-modern.md)) | Kotlin coroutines on Ktor. A `CancellationException` from a handler is rethrown; other exceptions become an `isError` result ([README](https://github.com/modelcontextprotocol/kotlin-sdk)) |
| JSON / schema | Jackson 3 by default (Jackson 2 pluggable) behind an SDK JSON abstraction. Tool `inputSchema`/`outputSchema` are given as JSON strings; inputs are validated before the handler runs. Annotation-driven schema generation (`@McpTool`, `@McpToolParam`) comes from Spring AI ([Spring AI annotations](https://docs.spring.io/spring-ai/reference/2.0-SNAPSHOT/api/mcp/mcp-annotations-overview.html)) | kotlinx.serialization. Schemas are hand-built with `ToolSchema(properties = buildJsonObject { ... })` ([README](https://github.com/modelcontextprotocol/kotlin-sdk)) |
| Other | Logging via SLF4J; pluggable authorization hooks, no built-in OAuth. Modern server: HMAC `requestState` codec, repository-based catalogs (per tenant, paginated) | Experimental Skills extension (SEP-2640). Response cache honoring `ttlMs` |

**Relevance to xvm** (inference; the codebase agent should check):
- lang/lsp-server is Kotlin on lsp4j, so the Kotlin SDK fits stylistically. Its Kotlin 2.3 floor and
  missing modern MRTR are the constraints.
- javatools is Java, so the Java SDK's modern server fits it. It would need the legacy server alongside
  for legacy clients.

---

## 3. Prior art: toolchains and IDEs exposing MCP

### 3.1 How hosts discover and launch servers

**Claude Code** ([MCP docs](https://code.claude.com/docs/en/mcp)):
- **Adding servers.** `claude mcp add --transport http|sse|stdio <name> ...` (stdio command after
  `--`), or JSON via `claude mcp add-json`. `type: "streamable-http"` is an alias for `http`; a `url`
  with no `type` is an error. WebSocket is `type: "ws"`.
- **Scopes.** Local (`~/.claude.json`, this project), project (`.mcp.json` in the repo, approved per
  workspace) and user (`~/.claude.json`), plus managed configuration. Plugins bundle servers in
  `.mcp.json` or `plugin.json`, started automatically when the plugin is enabled.
  `CLAUDE_PROJECT_DIR` is set in a spawned server's environment.
- **Runtime.** From v2.1.323 the client runs on TS SDK 2.x, supports 2026-07-28, and probes HTTP and
  stdio servers, falling back to the handshake (`MCP_PROTOCOL_NEGOTIATION=auto|legacy`). With the
  variable unset it can skip probing a stdio server for 7 days, e.g. after the server exits when asked.
- **Timeouts.** Raise `MCP_TIMEOUT` for servers needing more than 30 s to start. Per-server `timeout`;
  `MCP_TOOL_TIMEOUT` defaults to about 28 h. Idle limit 30 min on stdio and 5 min on HTTP, with
  progress counting as activity. Calls over 2 minutes auto-move to a background task.
- **Output limits.** Warning at 10,000 tokens; default max 25,000 (`MAX_MCP_OUTPUT_TOKENS`). Text
  results over 50,000 chars are saved to a file. Per-tool override via
  `_meta["anthropic/maxResultSizeChars"]`.
- **Tool search** (default). Only tool names and server instructions load up front. Descriptions and
  instructions are cut at 4,096 chars for up-front tools and 16,384 for searched tools.
  `_meta["anthropic/alwaysLoad"]` forces a tool to load up front.
- **Supported features.** `list_changed` (via `subscriptions/listen` on modern), elicitation (form and
  URL), resources as `@` mentions, prompts as commands, MCP tasks, MCP skills and MCP events.
  `roots/list` is served outside cloud sessions.
- **Claude Code as a server.** Claude Code can itself act as an MCP server.

**VS Code / GitHub Copilot.** As of Dec 2026, Copilot runs in a "Copilot harness". The editor's own MCP
client is the "deprecated Local harness"
([MCP configuration reference](https://code.visualstudio.com/docs/agents/reference/mcp-configuration)).
- **Native configuration.** Top-level `mcpServers` in workspace-root `.mcp.json` or
  `~/.copilot/mcp-config.json` (`$COPILOT_HOME`). `.vscode/mcp.json` and profile `mcp.json` (`servers`
  format) are the deprecated Local format. Eligible definitions are "forwarded", but not ones using
  `${input:...}`.
- **Discovery from other apps.** `chat.mcp.discovery.enabled` picks the sources. Copilot CLI discovery
  is on by default and the others are off. Install URLs (`vscode:mcp/...`) and a gallery also exist.
- **Extension API.** `contributes.mcpServerDefinitionProviders` in `package.json`, plus
  `vscode.lm.registerMcpServerDefinitionProvider(id, provider)`.
  - The provider supplies `provideMcpServerDefinitions()` returning `McpStdioServerDefinition` /
    `McpHttpServerDefinition`, an optional `resolveMcpServerDefinition()`, and
    `onDidChangeMcpServerDefinitions`.
  - "Eligible extension-provided definitions can be forwarded" to the Copilot runtime
    ([VS Code MCP guide](https://code.visualstudio.com/api/extension-guides/ai/mcp)).
  - The guide states neither the API's stable/proposed status nor a minimum engine **[unverified]**.
- **Capability support in Copilot** ([VS Code MCP guide](https://code.visualstudio.com/api/extension-guides/ai/mcp)).
  Tools: yes, under approval policies (`readOnlyHint` does not bypass approval). Elicitation: form and
  URL. Sampling: deprecated, but supported with per-server approval. MCP Apps: experimental. OAuth: yes.
  **Resources: only for MCP Apps**; the guide advises returning content in tool results instead.
  **Prompts: not exposed** (use skills). Roots: deprecated; "the editor's workspace folders don't
  establish which roots a native Copilot connection" gets.
- **Alternative.** VS Code also offers **Language Model Tools** (extension API, editor-only, with
  access to VS Code APIs) as an alternative to MCP tools
  ([AI extensibility overview](https://code.visualstudio.com/api/extension-guides/ai/ai-extensibility-overview)).
- **Tool-count cap.** I found no current documented cap **[unverified; an older 128-tool limit is
  folklore I could not confirm in current docs]**.

**JetBrains AI Assistant (client)** ([AI Assistant MCP](https://www.jetbrains.com/help/ai-assistant/mcp.html), 2026.3):
- Configured under Settings | Tools | AI Assistant | Model Context Protocol, or via `/` in chat, with
  "Import from Claude" (Claude Desktop configs).
- Transports: stdio, Streamable HTTP, legacy SSE. JSON format uses `mcpServers`.
- Each server has a global or project level, and stdio servers can set a working directory. New or
  changed servers can auto-enable.
- The page does not document support for resources, prompts, roots, sampling or elicitation
  **[unverified]**.

### 3.2 IDEs as MCP servers

**JetBrains built-in MCP server** (IntelliJ 2025.2+, bundled "MCP Server" plugin;
[IDEA 2026.3 help](https://www.jetbrains.com/help/idea/2026.3/mcp-server.html)):
- **Setup.** Enable under Settings | AI | MCP Server.
  - Auto-configures clients globally or per project: Junie, VS Code, Claude Code, Codex, Air, Copilot
    CLI.
  - Manual configs: "Copy SSE Config", "Copy Stdio Config", "Copy HTTP Stream Config".
  - "Brave mode" runs shell commands and run configurations without confirmation.
- **Tools (2026.3), by group.** Analysis: `analyze_calls`, `build_project`, `get_file_problems`,
  `get_project_dependencies`, `get_project_modules`, `lint_files`. Code insight: `get_symbol_info`.
  Database: about 14 tools. Debugger: 14 `xdebug_*` tools (breakpoints, stepping, evaluate, stack,
  threads, set variable, start session). Execution: `execute_run_configuration`,
  `get_run_configurations`. Files: `create_new_file`, `list_directory_tree`, `open_file_in_editor`, ….
  Also `reformat_file`, `apply_patch`, `read_file`, `rename_refactoring`, `search_file`/`search_regex`/
  `search_symbol`/`search_text`, `skill_search`, `execute_terminal_command`, the universal
  `execute_tool`, and VCS `get_repositories`/`git_status`.
- **Workspace handling.** Almost every tool takes **`projectPath`** ("Always provide this value if
  known to reduce ambiguous calls"), because one IDE may have several projects open.
- **Long operations.** Explicit `timeout` parameters. `execute_run_configuration` has `waitForExit`;
  on timeout the process keeps running and `exitCode` is omitted.
- **Token control.** "Router-only" tools are hidden from the tool list and reachable only through
  `execute_tool`, which "saves context".
- **Extension point** ([MPS guide](https://www.jetbrains.com/help/mps/writing-mps-mcp-tools-plugin.html)):
  - Depend on `com.intellij.mcpServer` and register `<mcpServer.mcpToolset implementation="..."/>`.
  - Each `@McpTool` `suspend fun` with `@McpDescription` becomes a tool. Its JSON schema is derived
    from the parameters.
  - The project is available as `currentCoroutineContext().project`, resolved from `projectPath`.
  - The guide advises `String` over enums, because unknown enum values cause raw serialization
    errors.
  - **An Ecstasy IntelliJ plugin could add Ecstasy tools to this server.** Whether JetBrains' generic
    `get_file_problems` and `rename_refactoring` already work for LSP4IJ-backed languages is
    **[unverified]**.
- **Protocol revision.** I could not determine which revision the JetBrains server speaks
  **[unverified]**.

**Xcode** ([Apple: giving external agents access](https://developer.apple.com/documentation/xcode/giving-external-agents-access-to-xcode)):
- Enable Xcode Tools under Settings > Intelligence, then connect with
  `claude mcp add --transport stdio xcode -- xcrun mcpbridge`.
- Apple's page names actions "such as building your app".
- A third-party post counts about 20 tools, including `BuildProject`, `GetBuildLog`, `RunAllTests` and
  `RunSomeTests` ([blog](https://blakecrosley.com/blog/xcode-mcp-claude-code)) **[secondary source]**.

### 3.3 Language toolchains with an MCP mode

**gopls**
([feature page](https://go.dev/gopls/features/mcp), [mcp.go](https://github.com/golang/tools/blob/master/gopls/internal/mcp/mcp.go),
[instructions.md](https://github.com/golang/tools/blob/master/gopls/internal/mcp/instructions.md)):
- **Status.** Experimental, gopls v0.20+, built on the official Go SDK.
- **Two modes.**
  - **Attached**: `gopls serve -mcp.listen=localhost:8092`. HTTP/SSE that shares the LSP session, so it
    sees unsaved buffers.
  - **Detached**: `gopls mcp` on stdio, headless, sees saved files only.
- **Default tools (8):** `go_workspace`, `go_package_api`, `go_diagnostics`, `go_rename_symbol`,
  `go_symbol_references`, `go_search`, `go_file_context`, `go_vulncheck`.
- **Disabled unless configured:** `go_file_metadata` (redundant), `go_context` ("can consume a lot of
  tokens"), `go_file_diagnostics` (misses breakage elsewhere), `go_references` ("requires a location,
  which models tend to get wrong. The symbolic variant seems to be easier to get right").
- **Instructions.** `gopls mcp -instructions` prints a workflow: workspace first, search, file context,
  references before edits, diagnostics after every edit, then tests.
- **Roots.** The server consumes MCP roots, with a `TODO ... deprecate roots following upstream SEP
  2577`.

**Dart and Flutter** (`dart mcp-server`, Dart 3.9+, "WIP… experimental";
[README](https://github.com/dart-lang/ai/tree/main/pkgs/dart_mcp_server),
[Flutter docs](https://docs.flutter.dev/ai/mcp-server)):
- About 24 tools in categories, many off by default: `analyze_files` (default on); one consolidated
  **`lsp`** tool with commands (`hover`, `signatureHelp`, `resolveWorkspaceSymbol`); `run_tests`
  ("ALWAYS use instead of `dart test`"), `dart_fix`, `dart_format`, `pub`, `pub_dev_search`;
  `read_package_uris`, `rip_grep_packages`; a `roots` tool; runtime tools through the Dart Tooling
  Daemon (`hot_reload`, `get_runtime_errors`, `widget_inspector`, `launch_app`, …); and one MCP prompt.
- **Roots.** Tools taking `root`/`roots` auto-discover the nearest `pubspec.yaml` or `.git`. The
  `roots` tool covers clients without MCP roots.
- **Distribution.** Ships inside an agent plugin with skills for Claude Code, Cursor, Codex and
  Antigravity.

**Rust.** I found no official rust-analyzer MCP mode. Community bridges exist, such as
[rust-analyzer-mcp](https://docs.rs/crate/rust-analyzer-mcp/0.2.0) and
[qkal/rustmcp](https://github.com/qkal/rustmcp) (read-only `ra_*` tools plus cargo tools).
RustRover gets the JetBrains server ([RustRover help](https://www.jetbrains.com/help/rust/mcp-server.html)).

**Kotlin.** JetBrains' [kotlin-lsp](https://github.com/Kotlin/kotlin-lsp) is a plain LSP server, and I
found no MCP mode **[unverified]**. It is offered to Claude Code as an **LSP plugin**
([Kotlin LSP plugin](https://claude.com/plugins/kotlin-lsp)). IntelliJ users get the JetBrains MCP
server.

**Swift.** I found no SourceKit-LSP MCP mode **[unverified]**. Apple's route is Xcode's
`xcrun mcpbridge` (3.2).

### 3.4 LSP-to-MCP and DAP-to-MCP bridges

- **[isaacphi/mcp-language-server](https://github.com/isaacphi/mcp-language-server)** (Go, BSD-3,
  "beta", last push 2026-03-01).
  - Wraps any stdio LSP server (`--workspace <dir> --lsp <cmd>`).
  - Tools: `definition`, `references`, `diagnostics`, `hover`, `rename_symbol`, `edit_file`
    (line-based multi-edit).
  - One workspace per server process.
- **[oraios/serena](https://github.com/oraios/serena)** (about 32k stars, active).
  - Two backends: an LSP abstraction for 40+ languages, or a paid JetBrains plugin.
  - Symbol-level, "agent-first" tools that avoid line numbers: `find_symbol`, `get_symbols_overview`,
    `find_referencing_symbols`, `find_declaration`, `find_implementations`, `rename_symbol`,
    `replace_symbol_body`, `insert_before/after_symbol`, `safe_delete_symbol`, diagnostics, memory
    tools, `activate_project`, `onboarding` ([tools](https://oraios.github.io/serena/01-about/035_tools.html)).
  - File and shell tools are "typically disabled by default" inside Claude Code and Codex because they
    overlap with the harness.
  - **v2 adds `serena_repl`**: one tool that runs Python against facades. It keeps intermediate results
    out of the conversation and avoids loading "the schemas of dozens of tools".
- **Others.** [blackwell-systems/agent-lsp](https://github.com/blackwell-systems/agent-lsp) (50–66
  tools, batch and speculative edits).
- **DAP bridges.** Several projects expose debugging: [mcp-debugger](https://github.com/debugmcpdev/mcp-debugger),
  [ctagard/dap-mcp](https://github.com/ctagard/dap-mcp), and a Delve `mcp-dap-server`. All bridge the
  Debug Adapter Protocol to tools such as launch, breakpoints, step, variables and evaluate. Maturity is
  unassessed **[unverified]**.
- **LSP4IJ.** I found no MCP integration **[unverified]**
  ([LSP4IJ](https://github.com/redhat-developer/lsp4ij)).

### 3.5 Non-MCP routes worth knowing

- **Claude Code LSP plugins.**
  - A plugin's `.lsp.json` or `lspServers` entry gives `command`, `args`, `extensionToLanguage`
    (required), `initializationOptions`, `settings`, `workspaceFolder`, timeouts, restart policy, and
    `diagnostics` (push after edits, default true).
  - Only stdio is used.
  - Source: [plugins reference](https://code.claude.com/docs/en/plugins-reference).
  - Claude then gets an `LSP` tool: definition, references, type info, file symbols, workspace symbol
    search, implementations, call hierarchy. It also gets automatic diagnostics after its own edits.
    The tool is read-only, so no rename
    ([tools reference](https://code.claude.com/docs/en/tools-reference),
    [code intelligence](https://code.claude.com/docs/en/plugins/code-intelligence)).
  - Plugin language servers do not run in cloud sessions.
  - **For Ecstasy this reuses lang/lsp-server as is.**
- **VS Code Language Model Tools.** Editor-local tools with full VS Code API access
  ([AI extensibility overview](https://code.visualstudio.com/api/extension-guides/ai/ai-extensibility-overview)).
- **JetBrains `McpToolset` extension point** (3.2).

### 3.6 Capability matrix (code intelligence)

| | Diagnostics | Definition | References | Rename | Hover/type | Symbol search | Outline | Build | Test | Run | Debug | Docs/API |
|---|---|---|---|---|---|---|---|---|---|---|---|---|
| gopls MCP | ✔ `go_diagnostics` | via file context | ✔ symbolic | ✔ | — | ✔ `go_search` | ✔ file context | (go build via shell) | advises `go test` | — | — | ✔ `go_package_api` |
| Dart MCP | ✔ `analyze_files` | via `lsp` | — | — | ✔ `lsp hover` | ✔ `resolveWorkspaceSymbol` | — | — | ✔ `run_tests` | ✔ `launch_app` | runtime errors, widget tree | ✔ pub.dev, package URIs |
| JetBrains MCP | ✔ `get_file_problems`, `lint_files` | via `get_symbol_info` | `analyze_calls` | ✔ | ✔ `get_symbol_info` | ✔ `search_symbol` | — | ✔ `build_project` | via run configs | ✔ | ✔ `xdebug_*` | — |
| mcp-language-server | ✔ | ✔ | ✔ | ✔ | ✔ | — | — | — | — | — | — | — |
| Serena (LSP backend) | ✔ | ✔ | ✔ | ✔ | — | ✔ `find_symbol` | ✔ | shell | shell | shell | JetBrains only | — |
| Claude Code LSP tool | ✔ auto after edits | ✔ | ✔ | ✗ (read-only) | ✔ | ✔ | ✔ | — | — | — | — | — |

Sources are the per-row links in 3.2–3.5. A "—" means not exposed as a dedicated tool in the sources
I read.

### 3.7 Workspace roots in practice

- **The spec deprecates roots.** Pass directories or files via tool parameters, resource URIs or
  configuration ([changelog](https://modelcontextprotocol.io/specification/2026-07-28/changelog)).
- **Implementations already work that way.** JetBrains: a `projectPath` parameter on every tool. Dart:
  auto-discovery from `pubspec.yaml`/`.git`, plus a `roots` tool. mcp-language-server: a `--workspace`
  flag. Serena: `activate_project`. Claude Code: `CLAUDE_PROJECT_DIR` in the server's environment. VS
  Code: `cwd` defaults to the workspace folder in the Local format; the Copilot harness guarantees no
  roots.
- **gopls** still consumes MCP roots but plans to drop them (3.3).
- **Takeaway:** derive the workspace from an explicit argument or the launch directory, and treat MCP
  roots as an optional hint.

### 3.8 Long operations in practice

- **Spec mechanisms.** Progress notifications, the Tasks extension (1.7) for durable handles, and
  explicit handles for state (1.8).
- **Hosts** (sources in 3.1–3.3). Claude Code treats progress as activity for its idle limit and
  auto-backgrounds calls after 2 minutes; on modern connections it handles task results. JetBrains
  uses `timeout` and `waitForExit` parameters and leaves processes running. Dart runs apps and polls
  logs through separate tools (`launch_app`, `get_app_logs`).

### 3.9 Lessons reported: tool count, token cost, output size

1. **Fewer, workflow-shaped tools beat one tool per API.** Consolidate, namespace, return high-signal
   and human-readable identifiers, and offer `concise`/`detailed` response modes (in one example
   concise used about a third of the tokens). When truncating, say how to narrow the request. Errors
   should be actionable text, not tracebacks
   ([Writing tools for agents](https://www.anthropic.com/engineering/writing-tools-for-agents), 2025-09-11).
2. **Tool definitions and intermediate results dominate context.** Presenting tools as code cut a
   workflow from 150,000 to 2,000 tokens, 98.7%
   ([Code execution with MCP](https://www.anthropic.com/engineering/code-execution-with-mcp), 2025-11-04).
   Serena v2's REPL and JetBrains' router-only tools apply the same idea; Claude Code's tool search
   defers definitions by default (3.1); the roadmap plans "progressive discovery" (1.16).
3. **Symbol-addressed beats position-addressed.** gopls disabled position-based references because
   models get locations wrong (3.3). Serena avoids line numbers by design (3.4).
4. **Disable token-heavy and redundant tools by default.** gopls (`go_context`), Dart (many tools off
   by default) and Serena (file and shell tools off inside harnesses) all do this.
5. **Output caps are real.** Claude Code warns at 10k tokens, cuts at 25k by default, and spills text
   over 50k chars to a file (3.1). Paginate and summarize.
6. **Ship instructions with the server.** Use `server/discover.instructions` or a skill: gopls'
   workflow text, Dart's plugin skills, and Claude Code's tool search, which leans on server
   instructions ([Claude Code MCP docs](https://code.claude.com/docs/en/mcp)).
7. **Deterministic tool order** improves prompt-cache hits (spec SHOULD,
   [tools](https://modelcontextprotocol.io/specification/2026-07-28/server/tools)).
8. **Hosts differ.** VS Code Copilot does not expose prompts and uses resources only for Apps; Claude
   Code uses both. Anything essential must therefore be reachable through tools (3.1).

---

## 4. An Ecstasy-native MCP library

### 4.1 What a server SDK consists of

Distilled from the Java modern package layout
([repo tree](https://github.com/modelcontextprotocol/java-sdk/tree/main/mcp-core/src/main/java/io/modelcontextprotocol/modern)),
the Go SDK `mcp/` package ([go-sdk](https://github.com/modelcontextprotocol/go-sdk/tree/main/mcp)) and
the spec sections above:

1. **JSON-RPC 2.0 layer.** Message codec; request/response correlation by id; notification dispatch;
   error objects with the MCP code ranges; concurrent handling with a single serialized writer (stdio).
2. **Schema types.** The spec's TypeScript schema is the source of truth, with a generated JSON Schema
   for tooling ([schema.ts / schema.json](https://github.com/modelcontextprotocol/specification/tree/main/schema/2026-07-28)).
   Java hand-writes it: `modern/McpSchema.java` is 4,171 lines.
3. **Request envelope.** Parse and validate `_meta` (version, capabilities, clientInfo, logLevel,
   progressToken); version negotiation (`-32022`); required-capability checks (`-32021`);
   `server/discover`; `serverInfo` in results.
4. **Feature registries.** Tools (definition, input/output schema, handler, annotations); resources and
   templates (RFC 6570 matching); prompts; completions. Pagination cursors, caching hints (`ttlMs`,
   `cacheScope`), deterministic ordering.
5. **Validation.** JSON Schema 2020-12 validation of tool inputs. Optionally `structuredContent`
   against `outputSchema`.
6. **MRTR support.** `InputRequiredResult` builders, an `InputResponses` accessor, and an
   integrity-protected `requestState` codec (Java ships `HmacRequestStateCodec`).
7. **Notifications.** `subscriptions/listen` with acknowledgment and `subscriptionId` tagging; a change
   broadcaster; progress emitters.
8. **Cancellation.** Map `notifications/cancelled` (stdio) or a client disconnect (HTTP) to
   cooperative cancellation of the handler.
9. **Transports.** stdio and Streamable HTTP (4.3). Optionally the legacy handshake and session
   transport for dual-era.
10. **Client side** (for Ecstasy programs as MCP clients). Request builder with the `_meta` envelope;
    era probe/fallback; MRTR retry loop with input handlers; subscription stream reader;
    discover/list caching. Java's modern client has `MultiRoundTripRequest`, `DiscoverCache`,
    `ToolCatalog`, `Deadlines` and a family of typed exceptions (repo tree above).
11. **Optional.** OAuth resource-server pieces (4.3), the Tasks extension, the Skills extension.

### 4.2 Size data

Measured 2026-12-24 by downloading the sources and counting lines with `wc -l`:

| Code | Lines (all) | Lines (non-blank, non-comment) | Scope |
|---|---|---|---|
| Java SDK `io.modelcontextprotocol.modern` (main) | 17,347 | ~10,500 | Modern client + server + schema + stdio/servlet/JDK-HTTP transports |
| — of which `McpSchema.java` | 4,171 | — | All 2026-07-28 types |
| — of which `modern/server/**` | 5,447 | — | Server features, repositories, MRTR, subscriptions, transports |
| Go SDK `mcp/*.go` (non-test) | 16,437 | ~10,300 | Client + server, legacy + modern, stdio/SSE/Streamable HTTP |

Sources: [java-sdk tree](https://github.com/modelcontextprotocol/java-sdk) and
[go-sdk tree](https://github.com/modelcontextprotocol/go-sdk), via the GitHub API, `main` branch.

**Estimate [inference, not measured].** A minimal Ecstasy server is a few thousand lines rather than
10k+. That is stdio only; tools and optionally resources; the modern envelope, `server/discover`,
progress and cancellation; no MRTR, no HTTP, no legacy. Each of dual-era support, Streamable HTTP and
MRTR plus the client side adds a comparable chunk.

### 4.3 What Streamable HTTP needs from the HTTP server

**Modern (2026-07-28)**
([streamable-http](https://modelcontextprotocol.io/specification/2026-07-28/basic/transports/streamable-http)):
- **Endpoint and status.** One POST route, with routing on `Content-Type` and `Accept`. Return 202 for
  notifications. Answer with `application/json`, or switch to `text/event-stream` per request.
- **SSE response streaming.** Write `data:` events and flush each one immediately, with proxy
  buffering disabled (`X-Accel-Buffering: no`). Hold the response open for long `subscriptions/listen`
  streams, with periodic `:` comment keep-alives. **Detect client disconnect** and cancel the handler.
- **Headers.** Read `MCP-Protocol-Version`, `Mcp-Method`, `Mcp-Name` and `Mcp-Param-*`, with
  case-insensitive names and Base64-sentinel decoding. Validate them against the body: 400 with
  `-32020`, 400 with `-32022`, 404 with `-32601`.
- **Security.** Validate `Origin` (403), bind to 127.0.0.1 by default, and support authentication.
- **No longer needed.** Session storage, the GET stream, `Last-Event-ID` replay buffers, server→client
  request correlation. This makes the transport fit a plain request/response web framework with
  streaming responses.

**Legacy (only for dual-era HTTP)**
([2025-11-25 transports](https://modelcontextprotocol.io/specification/2025-11-25/basic/transports)):
- `Mcp-Session-Id` issuance, validation and expiry (404), plus DELETE.
- A GET SSE stream for server-initiated messages, or 405.
- Optional event IDs and `Last-Event-ID` resumption with `retry`.
- Correlating client POSTs that carry responses to server-initiated requests.

**Authorization (optional, HTTP only)**
([authorization](https://modelcontextprotocol.io/specification/2026-07-28/basic/authorization)):
- Serve `/.well-known/oauth-protected-resource` (RFC 9728).
- Return 401 with `WWW-Authenticate: Bearer resource_metadata="…", scope="…"`.
- Validate bearer tokens, including audience and resource binding (RFC 8707). The authorization server
  itself is out of scope.

**stdio needs**
([stdio](https://modelcontextprotocol.io/specification/2026-07-28/basic/transports/stdio)):
- Line-buffered stdin reader; exclusive, serialized stdout writer.
- All logging to stderr; nothing else on stdout.
- Exit on EOF.
- Concurrent request handling, so that a long tool call does not block `notifications/cancelled` or
  other requests.

### 4.4 How SDKs generate JSON Schema for tool inputs

| SDK | Mechanism | Source |
|---|---|---|
| Python (v2, supports 2026-07-28) | Function type hints plus docstring; "`a: int, b: int` *is* the schema"; pydantic-based | [python-sdk README](https://github.com/modelcontextprotocol/python-sdk) |
| TypeScript v2 | [Standard Schema](https://standardschema.dev/) objects (Zod v4, Valibot, ArkType) passed as `inputSchema` | [typescript-sdk README](https://github.com/modelcontextprotocol/typescript-sdk) |
| Go | Generic `AddTool[In, Out]` infers input and output schemas from Go types by reflection (`google/jsonschema-go`); descriptions from `jsonschema` struct tags; also validates. `In` must be a struct or map | [go-sdk server.go](https://github.com/modelcontextprotocol/go-sdk/blob/main/mcp/server.go) |
| C# | `[McpServerToolType]` class, `[McpServerTool(Name=…)]` method, `[Description]` attributes; schema from method signature by reflection | [EverythingServer sample](https://github.com/modelcontextprotocol/csharp-sdk/blob/main/samples/EverythingServer.Core/Tools/AddTool.cs) (reflection detail **[unverified]**) |
| Java core | Hand-written JSON Schema strings; validated before the handler runs | [server-modern docs](https://github.com/modelcontextprotocol/java-sdk/blob/main/docs/server-modern.md) |
| Java + Spring AI | `@McpTool` / `@McpToolParam(description, required)` with "automatic JSON schema generation"; injected context params excluded | [Spring AI MCP annotations](https://docs.spring.io/spring-ai/reference/2.0-SNAPSHOT/api/mcp/mcp-annotations-overview.html) |
| Kotlin SDK | Hand-built `ToolSchema(properties = buildJsonObject { … })` | [kotlin-sdk README](https://github.com/modelcontextprotocol/kotlin-sdk) |
| JetBrains `McpToolset` | Derived from Kotlin `suspend fun` parameters, with `@McpDescription` per parameter; defaults mark optional parameters | [MPS guide](https://www.jetbrains.com/help/mps/writing-mps-mcp-tools-plugin.html) |

**Pattern.** The mature SDKs (Python, Go, C#, Spring) derive the schema from the host language's type
system plus a description annotation, and validate inputs with the same schema. Ecstasy can do the same
from method signatures through its runtime type information.

The mapping needed **[inference]**: primitives → `integer`/`number`/`string`/`boolean`;
`List`/arrays → `array`; `Map<String, …>`/records → `object` with `required`; enums → `enum`;
nullable `T?` → not required; annotations → `description`, `minimum`, `format`, ….

JetBrains' advice ([MPS guide](https://www.jetbrains.com/help/mps/writing-mps-mcp-tools-plugin.html)):
make optional parameters explicit with defaults, prefer strings over enums for robustness, and accept
a scalar or an array for list parameters.

---

## 5. What full support means

Proposed tiers, in spec terms. "Server" is an Ecstasy toolchain server (compiler, LSP or runtime
exposing MCP). "Library" is an Ecstasy-native MCP SDK. This is my synthesis of sections 1–4, not a
spec definition.

### Minimum: a useful, correct local server

- **Transport.** stdio, per the spec: newline framing, stderr logging, exit on EOF, concurrent requests,
  `notifications/cancelled`.
- **Protocol era.** Dual-era on stdio: answer `server/discover` and modern `_meta` requests, and also
  `initialize`/`initialized`/`ping` for legacy clients. Claude Code probes, but the Inspector and many
  SDK clients default to legacy (0.3).
- **Capabilities.** `tools` only, with `resultType`, the error codes and `serverInfo`.
- **Tool set.** 5–8 symbol-addressed tools with good descriptions, plus server `instructions`:
  diagnostics (file or workspace), symbol search, definition or source of a symbol, references, module
  or type API summary, build/compile, test.
- **Tool behavior.** `isError` for actionable failures; output kept under about 25k tokens with paging
  and truncation hints; deterministic tool order.
- **Workspace.** From an explicit argument or the launch directory; MCP roots not required.
- **Progress** notifications for build and test.
- **Validation.** Passes the Inspector CLI smoke tests.
- **Cheapest complement (not MCP).** A Claude Code LSP plugin entry for lang/lsp-server (3.5).

### Solid: matches the leading toolchain servers

Everything in Minimum, plus:
- **`structuredContent` + `outputSchema`** on data-returning tools, with the text mirror kept.
- **Rename** (a write tool), with `destructiveHint`/`idempotentHint`/`readOnlyHint` annotations.
- **Resources and templates** for docs, module sources and build logs (e.g. `xtc://module/{name}`),
  plus `resource_link` in tool results and the `completions` capability for template variables.
  Remember that VS Code Copilot only uses resources for Apps.
- **Prompts** (Claude Code exposes them as commands).
- **`listChanged` via `subscriptions/listen`** (modern) and unsolicited `list_changed` (legacy).
- **MRTR elicitation** where user confirmation is needed (form mode), with an HMAC `requestState`.
- **Caching hints** with correct `ttlMs`/`cacheScope`.
- **Streamable HTTP** (modern) with Origin validation and localhost binding. This makes the official
  **conformance suite runnable**; target the 37 required 2026-07-28 server scenarios.
- **Editor registration** of the server. VS Code: `registerMcpServerDefinitionProvider`, plus a native
  `.mcp.json`/Copilot config snippet. IntelliJ: an `McpToolset` contribution to JetBrains' server, or a
  plugin-registered stdio server. Claude Code: a plugin bundling the MCP server, the LSP server and
  skills.

### Full: complete spec coverage, server and client

Everything in Solid, plus:
- **100% of the 2026-07-28 required server scenarios**, plus the legacy (2025-11-25) requirement set
  for dual-era. This is the bar for a Tier 1-equivalent library
  ([SDK tiers](https://modelcontextprotocol.io/community/sdk-tiers)).
- **Full MRTR** on `tools/call`, `resources/read` and `prompts/get`: elicitation form and URL, and
  multi-round flows. Sampling and roots inputs only for legacy compatibility, as they are deprecated.
- **The Tasks extension** for long builds and test runs: `tasks/get`, `tasks/update`, `tasks/cancel`,
  durable task IDs (Claude Code already consumes it).
- **Legacy Streamable HTTP** (sessions, GET stream, resumability) for dual-era HTTP, or an explicit
  decision to be modern-only on HTTP.
- **Authorization** for remote deployment: RFC 9728 metadata, 401 with `WWW-Authenticate`, token
  validation.
- **Optional extensions:** Skills (ship Ecstasy coding skills from the server), MCP Apps, Events.
- **Ecstasy-native library** covering both server and **client** roles: schema-from-signature tool
  definitions, JSON Schema 2020-12 validation, stdio + Streamable HTTP transports over the Ecstasy web
  stack, era probe/fallback in the client, and the conformance harness wired into CI (server via
  `--url`, client via `--command`).
- **Watch list for 2027-03-30** (1.16): tool-result shape redesign, HTTP-over-stdio, progressive
  discovery, Tasks promotion to core. Keep transport and result-building isolated so these land as
  local changes.

---

## Unverified items and open questions

- Whether the conformance suite can test a **stdio** server directly (README shows only `--url`).
- Which MCP revision the **JetBrains** built-in server and **JetBrains AI Assistant** speak, and whether
  JetBrains' generic tools (`get_file_problems`, `rename_refactoring`) work for **LSP4IJ**-backed
  languages.
- Whether VS Code's `registerMcpServerDefinitionProvider` is stable in the current engine, and whether
  VS Code has a current tool-count cap.
- The C# SDK's exact schema-generation mechanism.
- The full tool list of Xcode's `mcpbridge`, from Apple's own documentation.
- Kotlin SDK license: README badge (Apache-2.0) vs LICENSE text (mixed MIT/Apache transition).
- Per-revision details for 2024-11-05 through 2025-06-18 (background knowledge, not re-fetched).
