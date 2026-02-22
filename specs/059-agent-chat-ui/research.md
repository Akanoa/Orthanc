# Research: Agent Chat UI

## Decision 1: Markdown Rendering Library

**Decision**: Use **marked** (v17.x) with **DOMPurify** (v3.x) for XSS sanitization.

**Rationale**:
- Native ESM build (`lib/marked.esm.js`) — fits the existing no-bundler `<script type="module">` pattern perfectly.
- ~40 KB minified (~14 KB gzipped), well under the 50 KB budget for the markdown library alone.
- Full feature set: fenced code blocks (with language class), bold, italic, links, ordered/unordered lists, inline code.
- Custom renderer API makes Prism.js integration straightforward for code block highlighting.
- Very actively maintained (15M+ weekly npm downloads, v17.x as of 2026).

**Alternatives considered**:
- **markdown-it** (v14.x): Better default security (HTML escaped), CommonMark compliant, but no native ESM build (awkward for this project), and 2.5x larger (~100 KB). Would require UMD global or CDN ESM wrapper.
- **snarkdown** (v2.0): Tiny (1 KB) but missing ordered lists, partial fenced code block support, unmaintained since 2020. Not viable.
- **showdown** (v2.1): No ESM build, larger than marked (~73 KB), lower maintenance activity. No advantage over marked.

**XSS mitigation**: marked outputs raw HTML and does not sanitize. DOMPurify (~26 KB minified, ~10 KB gzipped) is the industry-standard solution. All agent message content passes through `DOMPurify.sanitize()` before DOM insertion.

---

## Decision 2: Syntax Highlighting Library

**Decision**: Use **Prism.js** (v1.29+) with the **autoloader plugin** via CDN.

**Rationale**:
- Core is tiny (~6 KB minified, ~2 KB gzipped).
- Autoloader plugin (~3 KB) loads language grammars on demand from CDN — no need to bundle all languages upfront.
- Works from CDN with zero build step (script tags for core + autoloader + theme CSS).
- Good theme support (dark themes like "okaidia" or "tomorrow" fit the existing dark code block style in app.css).
- Integration with marked is straightforward via custom renderer that calls `Prism.highlight()`.

**Alternatives considered**:
- **highlight.js**: Common bundle is ~37 KB gzipped (includes ~40 languages). No autoloader — full bundle or custom build (requires build step). Heavier for same coverage.
- **Shiki**: ~280 KB gzipped (WASM-based). Designed for server-side/build-time. Disqualified for client-side use.

**Total payload estimate**:

| Component | Minified | Gzipped |
|-----------|----------|---------|
| marked | ~40 KB | ~14 KB |
| DOMPurify | ~26 KB | ~10 KB |
| Prism core | ~6 KB | ~2 KB |
| Prism autoloader | ~3 KB | ~1 KB |
| Prism theme CSS | ~1 KB | < 1 KB |
| **Total** | **~76 KB** | **~28 KB** |

Language grammars load on demand (1-5 KB each, cached by browser).

---

## Decision 3: SSE Client Pattern

**Decision**: Use the built-in browser `EventSource` API for the real-time connection. For the mock layer, simulate SSE with `setTimeout`/`setInterval`.

**Rationale**:
- `EventSource` is natively supported in all target browsers (Chrome, Firefox, Safari, Edge).
- Built-in reconnection: `EventSource` automatically reconnects on connection loss with configurable retry interval.
- The mock layer wraps the same interface pattern (`onmessage`, `onerror`, `close()`) so the chat view code is backend-agnostic — swapping mock for real SSE requires changing only the connection URL.
- No additional library needed.

**Mock SSE design**:
- `MockEventSource` class that mimics the `EventSource` interface.
- On construction, emits mock agent responses after a configurable delay (simulating agent "thinking" time).
- Supports `readyState` (CONNECTING=0, OPEN=1, CLOSED=2) and dispatches `open`, `message`, `error` events.
- Simulates disconnection/reconnection for testing connection status UI.

---

## Decision 4: Chat Route Pattern

**Decision**: `#/tenants/:tenantId/projects/:projectId/chat/:agentRole`

**Rationale**:
- Follows the existing route hierarchy (`#/tenants/:tid/projects/:pid/...`).
- The `:agentRole` parameter identifies which agent the user is chatting with (e.g., "analyst", "architect").
- Aligns with the spec's scope of one-to-one chat (user with a single agent).
- The "Back to project" button navigates to `#/tenants/:tid/projects/:pid`.

**Alternatives considered**:
- Using a modal/overlay on the project page: Would complicate the nodes.js view (already ~1800 lines). A separate route keeps views focused.
- Using agent UUID instead of role name: Role names are more human-readable in the URL and in the header. Agent roles are project-scoped and unique within a project.

---

## Decision 5: CDN Strategy

**Decision**: Load marked and DOMPurify as ES modules via jsDelivr CDN. Load Prism.js via classic script tags (UMD) from cdnjs.

**Rationale**:
- marked and DOMPurify have native ESM builds, so they can be imported cleanly in `<script type="module">` blocks.
- Prism.js does not have a native ESM build. Its autoloader plugin relies on global scope (`window.Prism`). Loading via classic `<script>` tags (before the module scripts) makes `Prism` available as a global, which is the standard Prism usage pattern.
- jsDelivr and cdnjs are both reliable, high-availability CDNs already in common use.

**CDN URLs**:
```html
<!-- Prism.js (UMD, loaded before modules) -->
<link rel="stylesheet" href="https://cdnjs.cloudflare.com/ajax/libs/prism/1.29.0/themes/prism-tomorrow.min.css">
<script src="https://cdnjs.cloudflare.com/ajax/libs/prism/1.29.0/components/prism-core.min.js"></script>
<script src="https://cdnjs.cloudflare.com/ajax/libs/prism/1.29.0/plugins/autoloader/prism-autoloader.min.js"></script>
```

```js
// ES module imports (in markdown.js)
import { marked } from "https://cdn.jsdelivr.net/npm/marked/lib/marked.esm.js";
import DOMPurify from "https://cdn.jsdelivr.net/npm/dompurify/dist/purify.es.mjs";
```
