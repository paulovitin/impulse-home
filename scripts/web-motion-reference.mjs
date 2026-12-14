// Capture the original viewer in the separate DEMO comparison APK.
// Run against a dedicated emulator with the vehicle desktop selected.
import {writeFileSync} from 'node:fs';
import {setTimeout as sleep} from 'node:timers/promises';
import {adb, attach} from './device-cdp.mjs';

const output = process.argv[2];
if (!output) throw new Error('Expected an output JSON path');
const actions = ['drag', 'picker', 'tilt', 'pinch', 'open', 'close'];
if (process.argv.includes('--repeat-drag')) actions.splice(1, 0, 'dragRepeat');
const pkg = 'com.havalh6.viewer.webcomparison';
const activity = pkg + '/com.havalh6.viewer.MainActivity';
if (adb(['shell', 'getprop', 'ro.kernel.qemu']) !== '1')
  throw new Error('Select the comparison emulator with ANDROID_SERIAL');
adb(['shell', 'am', 'start', '-W', '-n', activity]);
const cdp = await attach(pkg, activity);
const run = cdp.evaluate;
const views = {};

async function waitFor(condition, timeout = 16000) {
  const until = Date.now() + timeout;
  do {
    if (await run(`!!(${condition})`)) return;
    await sleep(180);
  } while (Date.now() < until);
  throw new Error('Timed out waiting for ' + condition);
}

// These functions run in the original page. Only the main color pass counts.
function setup() {
  const a = window.__app, c = a.controls, r = a.renderer, canvas = r.domElement;
  const initial = {
    trim: a._currentTrim().key, preset: a.state.cameraPreset,
    flags: Object.fromEntries(['powertrainOn', 'camOrbitEnabled', 'camCycleEnabled',
      'camEventEnabled'].map(k => [k, a.state[k]])),
    width: canvas.clientWidth, height: canvas.clientHeight, damping: c.dampingFactor,
    rotateSpeed: c.rotateSpeed, minDistance: c.minDistance, maxDistance: c.maxDistance,
  };
  if (!c.enabled || a._desktopIndex !== 1 || a.state.firstRunSetupOpen ||
      initial.width !== 1920 || initial.height !== 720) return null;
  clearInterval(a._demoDoorTicker);
  a.setState({powertrainOn: false, camOrbitEnabled: false, camCycleEnabled: false, camEventEnabled: false});
  a._applyPowertrainVisibility(false, true);
  a.requestRender(4);
  const v = a.camera.position.clone();
  const trace = window.__motion = {
    frames: [], touch: [], start: performance.now(),
    reset() {
      this.frames = [];
      this.touch = [];
      this.start = performance.now();
      this.record();
    },
    record() {
      const time = performance.now() - this.start;
      v.copy(a.camera.position).sub(c.target);
      const pan = a._userPanPx;
      this.frames.push([time, Math.atan2(v.z, -v.x) * 180 / Math.PI,
        Math.atan2(v.y, Math.hypot(v.x, v.z)) * 180 / Math.PI, v.length() / a._fitDist,
        pan.x, pan.y, a._doorProgress.fl, a._windowCornerProgress.fl, a._trunkProgress,
        a._mirrorsProgress, a._sunroofProgress, a._curtainProgress, a._camAnim?.t ?? 1]);
    },
  };
  const draw = r.render;
  r.render = function(scene, camera, ...args) {
    if (scene === a.scene && camera === a.camera && !r.getRenderTarget() && r.autoClear) trace.record();
    return draw.call(this, scene, camera, ...args);
  };
  return initial;
}

function gesture(name) {
  const canvas = window.__app.controls.domElement, trace = window.__motion;
  function dispatch(type, pointerId, clientX, clientY) {
    trace.touch.push([performance.now() - trace.start, type, clientX, clientY, pointerId]);
    canvas.dispatchEvent(new PointerEvent(type, {pointerId, pointerType: 'touch',
      isPrimary: pointerId === 11, clientX, clientY, bubbles: true,
      buttons: type === 'pointerup' ? 0 : 1, cancelable: true}));
  }
  // The browser does not create system pointer IDs for synthetic events.
  canvas.setPointerCapture = canvas.releasePointerCapture = () => {};
  try {
    trace.reset();
    if (name === 'pinch') {
      dispatch('pointerdown', 11, 900, 260);
      dispatch('pointerdown', 12, 1020, 260);
      dispatch('pointermove', 11, 870, 260);
      dispatch('pointermove', 12, 1050, 260);
      dispatch('pointerup', 12, 1050, 260);
      dispatch('pointerup', 11, 870, 260);
    } else {
      const x = name === 'drag' ? 780 : 960;
      const y = name === 'drag' ? 260 : 332;
      dispatch('pointerdown', 11, 960, 260);
      dispatch('pointermove', 11, x, y);
      dispatch('pointerup', 11, x, y);
    }
  } finally {
    delete canvas.setPointerCapture;
    delete canvas.releasePointerCapture;
  }
}

function parts(target) {
  const a = window.__app;
  window.__motion.reset();
  a._doorTargets = {fl: target, fr: target, rl: target, rr: target};
  a._windowCornerTargets = {...a._doorTargets};
  a._trunkTarget = a._mirrorsTarget = target;
  a._curtainStep = a._sunroofStep = .02;
  a._sunroofTarget = a._curtainTarget = target;
  a.requestRender(8);
}

async function select(trim) {
  const key = JSON.stringify(trim);
  await run(`__app._selectTrim(${key}); true`);
  await waitFor(`__app._currentTrim().key === ${key} && __app._currentTrim().body === __app.state.modelVariant
    && !__app.state.loading && !!__app.model && !__app.state.catalogLoadingKey`, 30000);
  await sleep(1400);
}

async function preset(name) {
  await run(`__motion.reset(); __app.setCameraPreset(${JSON.stringify(name)}); true`);
  await sleep(1450);
  await waitFor('!__app._camAnim && __app.state.cameraPreset === ' + JSON.stringify(name));
}

let appInfo;
try {
  await waitFor('window.__app && __app._introPlayed && !__app._introActive && !__app._intro && __app.model && __app._perf.mainTris > 10000', 40000);
  appInfo = await run(`(${setup})()`);
  if (!appInfo) throw new Error('Expected the 1920 × 720 vehicle desktop with orbit enabled');
  for (const trim of ['phev34', 'hev', 'phev19', 'gt']) {
    await select(trim);
    await preset('front');
    for (const action of actions) {
      if (action === 'picker') await preset('frontTopSide');
      else if (action === 'open' || action === 'close') {
        const target = action === 'open' ? 1 : 0;
        if (target) await preset('frontTopSide');
        await run(`(${parts})(${target}); true`);
        await waitFor('__app._trunkProgress === ' + target);
        await sleep(300);
      } else {
        if (action === 'dragRepeat') await preset('front');
        const command = action === 'dragRepeat' ? 'drag' : action;
        await run(`(${gesture})(${JSON.stringify(command)}); true`);
        await sleep(2600);
      }
      const key = trim + '-' + action;
      const data = await run('({frames: __motion.frames, touch: __motion.touch, desk: __app._desktopIndex})');
      if (data.desk !== 1 || data.frames.length < 2) throw new Error('Incomplete trace ' + key);
      views[key] = data;
      console.log(key, data.frames.length);
    }
  }
  writeFileSync(output, JSON.stringify({appInfo, views}) + '\n');
} finally {
  try {
    if (appInfo) {
      await select(appInfo.trim);
      await preset(appInfo.preset || 'frontTopSide');
      await run(`__app.setState(${JSON.stringify(appInfo.flags)}); true`);
      await sleep(400);
    }
  } finally {
    cdp.close();
    adb(['forward', '--remove', 'tcp:' + cdp.port]);
    adb(['shell', 'am', 'force-stop', pkg]);
  }
}
