/*
 * Remaining EV km on the cycle chart. History scales the all-time full-charge
 * distance by the SOC still in the pack. The car reference uses the remaining
 * kilometres the car is quoting. This charge's own burn is not an input.
 */
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { resolve } from 'node:path';
import { fileURLToPath } from 'node:url';

const root = resolve(fileURLToPath(new URL('..', import.meta.url)));
const SOURCE = readFileSync(resolve(root, 'index.html'), 'utf8').replace(/\r\n/g, '\n');

function methodText(html, name) {
  const start = html.indexOf(`  ${name}(`);
  if (start < 0) throw new Error(`missing ${name}()`);
  const brace = html.indexOf('{', start);
  let depth = 0;
  for (let i = brace; i < html.length; i++) {
    if (html[i] === '{') depth++;
    if (html[i] === '}' && --depth === 0) return html.slice(start, i + 1).trim();
  }
  throw new Error(`unterminated ${name}()`);
}

function load(html) {
  return new Function(`return function ${methodText(html, '_rangeBurnForecast')}`)();
}

const now = { useHist: true, soc0: 100, yNow: 69, xNow: 22.2, allTimeAvg100: 218, hist0: 147, carRemain: 113, oem0: 170 };
const car = { ...now, useHist: false };

const SCENARIOS = {
  'history remaining is the SOC still left at the all-time rate': (forecast) => {
    const r = forecast(now);
    assert.ok(Math.abs(r.remainKm - 150.42) < 0.01);
    assert.ok(Math.abs(r.forecastEnd - 172.62) < 0.01);
    assert.equal(r.ref0, 218);
  },
  'history ignores the car estimate and this charge': (forecast) => {
    const r = forecast({ ...now, carRemain: 10, oem0: 40 });
    assert.ok(Math.abs(r.remainKm - 150.42) < 0.01);
  },
  'history without all-time charges falls back to the charge-start estimate': (forecast) => {
    const r = forecast({ ...now, allTimeAvg100: NaN });
    assert.ok(Math.abs(r.remainKm - 101.43) < 0.01);
    assert.equal(r.ref0, 147);
  },
  'car reference uses the remaining kilometres the car quotes': (forecast) => {
    const r = forecast(car);
    assert.equal(r.remainKm, 113);
    assert.ok(Math.abs(r.forecastEnd - 135.2) < 0.01);
    assert.ok(Math.abs(r.ref0 - 113 / 0.69) < 0.01);
  },
  'car reference ignores the all-time rate': (forecast) => {
    const r = forecast({ ...car, allTimeAvg100: 400, hist0: 400 });
    assert.equal(r.remainKm, 113);
  },
  'car reference without a live quote scales the starting forecast': (forecast) => {
    const r = forecast({ ...car, carRemain: NaN });
    assert.ok(Math.abs(r.remainKm - 117.3) < 0.01);
    assert.equal(r.ref0, 170);
  },
};

function run(html) {
  const forecast = load(html);
  const failed = [];
  for (const [name, scenario] of Object.entries(SCENARIOS)) {
    try { scenario(forecast); } catch (e) { failed.push(name); }
  }
  return failed;
}

const clean = run(SOURCE);
assert.deepEqual(clean, [], `burn forecast scenarios failed: ${clean.join(', ')}`);

const MUTANTS = {
  'history uses the car quote': ['if (o.useHist) {', 'if (false) {'],
  'car reference uses all-time history': ['if (o.useHist) {', 'if (true) {'],
  'remaining forgets the SOC still in the pack': ['remain = share * refFull;', 'remain = refFull;'],
};

for (const [name, [from, to]] of Object.entries(MUTANTS)) {
  const hits = SOURCE.split(from).length - 1;
  assert.equal(hits, name.startsWith('remaining') ? 3 : 1, `mutant anchor count for ${name}: ${hits}`);
  const failed = run(SOURCE.replace(from, to));
  assert.ok(failed.length > 0, `no scenario catches the mutant: ${name}`);
}

console.log(`range burn forecast: ok (${Object.keys(SCENARIOS).length} scenarios, ${Object.keys(MUTANTS).length} mutants caught)`);
