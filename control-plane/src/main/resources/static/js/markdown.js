// Markdown rendering wrapper — marked + DOMPurify + Prism.js syntax highlighting

import { marked } from "https://cdn.jsdelivr.net/npm/marked/lib/marked.esm.js";
import DOMPurify from "https://cdn.jsdelivr.net/npm/dompurify/dist/purify.es.mjs";

// Custom renderer for Prism.js code highlighting
const renderer = new marked.Renderer();
renderer.code = function ({ text, lang }) {
  const language = lang && Prism.languages[lang] ? lang : "plain";
  let highlighted;
  if (Prism.languages[language]) {
    highlighted = Prism.highlight(text, Prism.languages[language], language);
  } else {
    highlighted = text
      .replace(/&/g, "&amp;")
      .replace(/</g, "&lt;")
      .replace(/>/g, "&gt;");
  }
  return `<pre class="language-${language}"><code class="language-${language}">${highlighted}</code></pre>`;
};

marked.setOptions({ renderer, breaks: true });

/**
 * Render markdown content to sanitized HTML.
 * @param {string} content - Raw markdown string
 * @returns {string} Sanitized HTML string
 */
export function renderMarkdown(content) {
  const raw = marked.parse(content);
  return DOMPurify.sanitize(raw);
}
