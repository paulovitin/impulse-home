import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { resolve } from 'node:path';
import { fileURLToPath } from 'node:url';

const root = resolve(fileURLToPath(new URL('..', import.meta.url)));
const java = readFileSync(resolve(root, 'app/src/main/java/com/havalh6/viewer/MainActivity.java'), 'utf8').replace(/\r\n/g, '\n');

assert.ok(java.includes('case "power": drawPower'));
assert.ok(java.includes('sanitizePowerState'));
assert.ok(java.includes('sanitizePowerVariant'));
assert.ok(java.includes('drawPowerBatteryCells'));
assert.ok(java.includes('drawPowerTopRoute'));
assert.ok(java.includes('drawPowerWheelTraction'));
assert.ok(java.includes('www/assets/power/graphics/'));
assert.ok(java.includes('Abre os detalhes do fluxo de energia.'));

console.log('power card contract: OK');
