const { test } = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const crypto = require('node:crypto');
const { execFileSync } = require('node:child_process');
const read = p => fs.readFileSync(p, 'utf8');
const json = p => JSON.parse(read(p));
const hash = p => crypto.createHash('sha256').update(fs.readFileSync(p)).digest('hex');
const manifest = json('migration/manifest.json');
const requests = json('migration/source/requests.json');
const source = [...json('migration/source/pages-1.json'), ...json('migration/source/posts-1.json')];
const routeFile = url => path.join('target/site', new URL(url).pathname, 'index.html');
const decode = s => s.replace(/&#(x[0-9a-f]+|\d+);/gi, (_, n) => String.fromCodePoint(n[0].toLowerCase() === 'x' ? parseInt(n.slice(1), 16) : Number(n)))
  .replace(/&nbsp;/g, ' ').replace(/&amp;/g, '&').replace(/&lt;/g, '<').replace(/&gt;/g, '>').replace(/&quot;/g, '"').replace(/&apos;/g, "'");
const text = s => decode(s.replace(/<[^>]*>/g, ' ')).replace(/\s+/g, ' ').trim();

test('every public page/post keeps its original route, including unlisted placeholders', () => {
  assert.equal(source.length, 9); assert.equal(manifest.length, source.length);
  assert.deepEqual(manifest.map(p => p.url).sort(), source.map(p => p.link).sort());
  for (const p of manifest) {
    const html = read(routeFile(p.url));
    assert.equal((html.match(/<h1\b/g) || []).length, 1, p.url);
    assert.match(html, /<meta name="description" content="[^"]+"/);
    assert.match(html, /<html lang="en">/);
    assert.match(html, /href="#main"/);
    assert.equal(hash('content/modules/ROOT/pages/' + p.file), p.sha256);
  }
});

test('source paragraphs, headings, list text, and every inline destination survive conversion', () => {
  for (const p of source.filter(p => p.slug !== 'home')) {
    const html = read(routeFile(p.link));
    const article = html.match(/<article class="page-content">([\s\S]*?)<p class="source-note">/)[1];
    const rendered = text(article);
    for (const block of p.content.rendered.matchAll(/<(?:p|h2|li)\b[^>]*>([\s\S]*?)<\/(?:p|h2|li)>/g)) {
      const original = text(block[1]);
      if (original) assert.ok(rendered.includes(original), `${p.slug}: ${original}`);
    }
    for (const link of p.content.rendered.matchAll(/href="([^"]+)"/g))
      assert.ok([...article.matchAll(/href="([^"]+)"/g)].some(a => decode(a[1]) === decode(link[1])), `${p.slug}: missing ${link[1]}`);
  }
});

test('all captured response hashes and advertised collection totals match the frozen inventory', () => {
  for (const r of requests) assert.equal(hash('migration/source/' + r.file), r.sha256, r.url);
  for (const kind of ['pages', 'posts', 'comments', 'users']) {
    const r = requests.find(r => r.file === kind + '-1.json');
    assert.equal(Number(r.pages), Math.ceil(Number(r.total) / 100));
    assert.equal(json('migration/source/' + r.file).length, Number(r.total));
  }
  assert.equal(json('migration/source/comments-1.json').length, 0);
});

test('all captured images are served locally with byte-identical content', () => {
  const assets = requests.filter(r => r.file.startsWith('assets/'));
  assert.equal(assets.length, 14);
  for (const r of assets) {
    assert.match(r.contentType, /^image\//, r.url);
    const u = new URL(r.url);
    const local = u.hostname === 'cometd.org' ? u.pathname : '/partner-assets/' + path.basename(u.pathname);
    assert.equal(hash('target/site' + local), r.sha256);
  }
});

function files(dir) { return fs.readdirSync(dir, { withFileTypes: true }).flatMap(e => e.isDirectory() ? files(path.join(dir, e.name)) : [path.join(dir, e.name)]); }

test('all local links, images, styles, and fragments resolve; no automatic remote resources', () => {
  for (const file of files('target/site').filter(f => f.endsWith('.html') && !f.endsWith('404.html'))) {
    const html = read(file);
    assert.doesNotMatch(html, /<script\b|<iframe\b|<form\b|\son\w+=|javascript:/i);
    const base = new URL('/' + path.relative('target/site', file), 'https://preview.invalid');
    for (const a of html.matchAll(/\b(href|src)="([^"]+)"/g)) {
      const value = decode(a[2]);
      if (/^(https?:|mailto:)/.test(value)) { assert.equal(a[1], 'href', `${file}: remote resource ${value}`); continue; }
      const url = new URL(value, base);
      const target = path.join('target/site', decodeURIComponent(url.pathname), url.pathname.endsWith('/') ? 'index.html' : '');
      assert.ok(fs.existsSync(target), `${file}: ${value} -> ${target}`);
      if (url.hash) assert.ok(read(target).includes(`id="${url.hash.slice(1)}"`), `${file}: fragment ${value}`);
    }
  }
  assert.doesNotMatch(read('target/site/_/css/site.css'), /@import|url\(https?:/i);
});

test('legacy pages remain noindex and unlisted; dated copy is explicitly identified', () => {
  for (const slug of ['test', 'hello-world']) {
    assert.match(read(`target/site/${slug}/index.html`), /name="robots" content="noindex, follow"/);
    assert.match(read(`target/site/${slug}/index.html`), /legacy WordPress placeholder/);
    assert.doesNotMatch(read('target/site/index.html'), new RegExp(`href="/${slug}/"`));
  }
  assert.match(read('target/site/integration/index.html'), /last updated in 2015/);
  assert.match(read('target/site/messaging/index.html'), /original overview says/);
  assert.match(read('target/site/index.html'), /https:\/\/webtide.com\/category\/cometd\//);
});

test('the landing renders semantic feature cards and headings, without literal AsciiDoc', () => {
  const html = read('target/site/index.html');
  assert.equal((html.match(/class="exampleblock feature-card"/g) || []).length, 3);
  assert.equal((html.match(/class="exampleblock resource-card"/g) || []).length, 2);
  assert.match(html, /<h2[^>]*>Start with the CometD primer\.<\/h2>/);
  assert.doesNotMatch(html, /<p>={2,}|<p>image::|<p>xref:/);
});

test('offline generation is deterministic and does not alter the authored landing', () => {
  const before = read('migration/manifest.json');
  execFileSync('java', ['tools/Content.java', 'generate']);
  assert.equal(read('migration/manifest.json'), before);
});
