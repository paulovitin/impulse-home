// The rail and the full panel use the same three transparent chassis images.
import assert from 'node:assert/strict';
import {fileURLToPath} from 'node:url';
import {join} from 'node:path';
import sharp from 'sharp';

const assets = process.env.VIEWER_ASSETS_DIR || fileURLToPath(new URL('../assets/', import.meta.url));

function checkChassis({info, data}) {
  const {width, height, channels} = info;
  assert.deepEqual([width, height, channels], [350, 770, 4], 'chassis coordinate space and alpha');
  const alpha = i => data[i * channels + 3];
  for (const corner of [0, width - 1, width * (height - 1), width * height - 1]) {
    assert.equal(alpha(corner), 0, 'the card background should show through the corners');
  }
  assert(data.some((value, i) => i % channels === 3 && value === 255), 'empty chassis');
}

for (const variant of ['hev2', 'phev19', 'phev34']) {
  const file = join(assets, 'power', 'graphics', `approved-${variant}-chassis.png`);
  const image = await sharp(file).raw().toBuffer({resolveWithObject: true});
  checkChassis(image);
  assert.throws(() => checkChassis({...image, info: {...image.info, width: 351}}));
  assert.throws(() => checkChassis({...image, data: Buffer.alloc(image.data.length)}));
  image.data[3] = 255;
  assert.throws(() => checkChassis(image));
}
console.log('PASS native power chassis dimensions and transparency');
