// Assertions that record pass or fail, and golden files under bots/fixtures.
const fs = require('fs');
const path = require('path');

const FIXTURES = path.resolve(__dirname, '..', 'fixtures');

class Checks {
  constructor(suite, update) {
    this.suite = suite;
    this.update = update;
    this.passed = 0;
    this.failures = [];
  }

  ok(condition, label, detail = '') {
    if (condition) {
      this.passed++;
      console.log(`  ok   ${label}`);
    } else {
      this.failures.push(`${this.suite}: ${label}`);
      console.log(`  FAIL ${label}${detail ? `\n       ${String(detail).split('\n').join('\n       ')}` : ''}`);
    }
    return Boolean(condition);
  }

  eq(actual, expected, label) {
    const a = JSON.stringify(actual);
    const e = JSON.stringify(expected);
    return this.ok(a === e, label, `expected ${e}\n got      ${a}`);
  }

  match(text, pattern, label) {
    return this.ok(text !== null && text !== undefined && pattern.test(String(text)), label, `no match for ${pattern} in: ${text}`);
  }

  /** Any line of the list matches the pattern. */
  has(lines, pattern, label) {
    return this.ok(lines.some(line => pattern.test(line)), label, `no line matches ${pattern} in:\n${lines.join('\n')}`);
  }

  hasNot(lines, pattern, label) {
    const hit = lines.find(line => pattern.test(line));
    return this.ok(!hit, label, `unexpected line: ${hit}`);
  }

  /** Compares a value with bots/fixtures/<name>.json, writing it instead when updating. */
  golden(name, value, label = `golden ${name}`) {
    const file = path.join(FIXTURES, `${name}.json`);
    const text = `${JSON.stringify(value, null, 2)}\n`;
    if (value === null || value === undefined) return this.ok(false, label, 'no value to compare');
    if (this.update) {
      fs.mkdirSync(path.dirname(file), { recursive: true });
      fs.writeFileSync(file, text);
      return this.ok(true, `${label} (written)`);
    }
    if (!fs.existsSync(file)) return this.ok(false, label, `missing fixture ${file}; run with --update`);
    const expected = fs.readFileSync(file, 'utf8');
    return this.ok(expected === text, label, diff(expected, text));
  }
}

function diff(expected, actual) {
  const a = expected.split('\n');
  const b = actual.split('\n');
  const out = [];
  for (let i = 0; i < Math.max(a.length, b.length) && out.length < 30; i++) {
    if (a[i] !== b[i]) out.push(`line ${i + 1}: expected ${JSON.stringify(a[i])}`, `        got      ${JSON.stringify(b[i])}`);
  }
  return out.join('\n');
}

/** Replaces values that change between runs, so state pushes can be compared with fixtures. */
const VOLATILE = { time: '<time>', elapsedMs: '<ms>', seed: '<seed>', secondsLeft: '<n>', at: '<at>', progress: '<n>', border: '<n>', ahead: '<n>',
  best: '<time>', sumOfBest: '<time>' };
function normalize(value, key = '', parent = '') {
  if (Array.isArray(value)) return value.map(item => normalize(item, '', key));
  if (value && typeof value === 'object') {
    return Object.fromEntries(Object.entries(value).map(([k, v]) => [k, normalize(v, k, key)]));
  }
  if (key === 'id' && parent === 'set') return '<id>';
  if (key in VOLATILE && value !== null) return VOLATILE[key];
  return value;
}

/** Masks run-specific numbers in a chat line: times, seeds, ids, coordinates and distances. */
function scrub(line) {
  return line
    .replace(/[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}/g, '<uuid>')
    .replace(/srp-practice-[a-z0-9]{6}/g, 'srp-practice-<id>')
    .replace(/Practice worlds [a-z0-9]{6}\b/g, 'Practice worlds <id>')
    .replace(/\b(\d+:)?\d+:\d\d([.,]\d+)?[⁰¹²³⁴⁵⁶⁷⁸⁹]*/g, '<t>')
    .replace(/-?\d+(\.\d+)?, -?\d+(\.\d+)?, -?\d+(\.\d+)?/g, '<xyz>')
    .replace(/\b(Overworld|Nether|End) -?\d+ -?\d+ -?\d+/g, '$1 <x y z>')
    .replace(/-?\d{5,}/g, '<n>')
    .replace(/\b\d+ blocks\b/g, '<n> blocks');
}

module.exports = { Checks, normalize, scrub };
