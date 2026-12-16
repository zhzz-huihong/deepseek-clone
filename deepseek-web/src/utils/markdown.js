import { Marked } from "marked";
import DOMPurify from "dompurify";
import hljs from "highlight.js";

function escapeHtml(text) {
  return String(text)
    .replace(/&/g, "&amp;")
    .replace(/</g, "&lt;")
    .replace(/>/g, "&gt;")
    .replace(/"/g, "&quot;")
    .replace(/'/g, "&#39;");
}

const renderer = {
  code({ text, lang }) {
    const rawLang = (lang || "").trim().split(/\s+/)[0].toLowerCase();
    const validLang = rawLang && hljs.getLanguage(rawLang) ? rawLang : "";
    let highlighted;
    try {
      highlighted = validLang
        ? hljs.highlight(text, { language: validLang }).value
        : escapeHtml(text);
    } catch {
      highlighted = escapeHtml(text);
    }

    const displayLang = validLang || rawLang || "text";
    return `<div class="md-code-block"><div class="md-code-header"><span class="md-code-lang">${escapeHtml(displayLang)}</span><button type="button" class="md-copy-btn">复制</button></div><pre><code class="hljs${validLang ? ` language-${escapeHtml(validLang)}` : ""}">${highlighted}</code></pre></div>`;
  },

  link({ href, title, tokens }) {
    const label = this.parser.parseInline(tokens);
    const safeHref = href || "";
    const titleAttr = title ? ` title="${escapeHtml(title)}"` : "";
    return `<a href="${escapeHtml(safeHref)}"${titleAttr} target="_blank" rel="noopener noreferrer">${label}</a>`;
  },
};

const marked = new Marked({
  gfm: true,
  breaks: true,
  renderer,
});

export function renderMarkdown(source) {
  if (!source) {
    return "";
  }
  const rawHtml = marked.parse(source);
  return DOMPurify.sanitize(rawHtml, {
    ADD_ATTR: ["target", "rel"],
  });
}
