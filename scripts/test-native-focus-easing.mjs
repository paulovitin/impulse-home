// Exercise the popup's Java interpolation expressions against the CSS timing curves.
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';

const read = file => readFileSync(new URL('../' + file, import.meta.url), 'utf8');
const popup = read('app/src/main/java/com/havalh6/viewer/NativeFocusPopup.java');
const html = read('index.html');
assert.match(html, /\.hv-widget-card::after\s*\{[^}]*transition: opacity \.24s ease/);
assert.match(html, /\.hv-widget-card\s*\{[^}]*filter \.24s ease, opacity \.24s ease/);
assert.match(html, /\.hv-card-focus\s*\{[^}]*opacity \.2s ease,transform \.24s cubic-bezier\(\.2,\.75,\.2,1\)/);

// Solve x(u) = elapsed fraction before evaluating y(u).
function curve(x1, y1, x2, y2) {
  return { getInterpolation(x) {
    const cubic = (t, a, b) => 3*t*(1-t)**2*a + 3*t*t*(1-t)*b + t**3;
    let lo = 0, hi = 1;
    for (let i = 0; i < 36; i++) {
      const u = (lo + hi) / 2;
      if (cubic(u, x1, x2) < x) lo = u;
      else hi = u;
    }
    return cubic(hi, y1, y2);
  }};
}

function verify(source) {
  assert.ok(source.includes('transition.setDuration(duration)'));
  assert.ok(source.includes('new LinearInterpolator()'));
  assert.ok(source.includes('home.desktop.dimWidgets(darkness)'));
  assert.ok(source.includes('previous == null ? 0 : previous.dim'));
  assert.ok(source.includes('if (enter) openingFraction = t'));
  const resume = new Function('previous','motion','dim','frame',
    'let openingFraction,startMotion,startDim,startAlpha;'+
    source.match(/openingFraction = previous == null[^;]+;[\s\S]+?startAlpha = [^;]+;/)[0]+
    'return [openingFraction,startMotion,startAlpha,startDim];');
  assert.ok(source.includes('transition.setCurrentFraction(openingFraction)'));
  const [move, fade] = [...source.matchAll(/new PathInterpolator\(([^)]+)\)/g)]
    .map(([, args]) => curve(...args.replaceAll('f', '').split(',').map(Number)));
  // Evaluate the same Java expressions with a linear clock, including interrupted transitions.
  const timing = source.slice(source.indexOf('private void animate(boolean enter')).match(/float target = [^;]+;[\s\S]+?int duration = [^;]+;/)[0]
    .replaceAll('float ', 'const ').replace('int duration = (int)', 'const duration =');
  const phase = source.match(/float phase\(float elapsed, float duration\) \{\s*(return [^;]+;)/)[1];
  const update = source.match(/float elapsed = t \* duration;[\s\S]+?apply\([^;]+;/)[0].replaceAll('float ', 'const ');
  const animate = new Function('MOVE','FADE','enter','startMotion','startAlpha','startDim',
    timing + ' function phase(elapsed,duration){' + phase + '} ' +
    'return {duration, times:[moveMs,fadeMs,dimMs], at(t){let frame; const apply=(...v)=>frame=v;' +
    update + 'return frame;}};');
  const curves = [curve(.2,.75,.2,1), curve(.25,.1,.25,1), curve(.25,.1,.25,1)];
  const full = [240,200,240];
  const labels = ['motion', 'opacity', 'widget dimming'];
  function check(enter, start, factors) {
    const a = animate(move, fade, enter, ...start);
    const times = full.map((d,i)=>d*factors[i]);
    times.forEach((d,i)=>assert.ok(Math.abs(d-a.times[i])<1e-6, labels[i]+' duration'));
    assert.equal(a.duration, Math.ceil(Math.max(...times)));
    for (let ms=0; ms<=a.duration; ms++) {
      const frame = a.at(a.duration ? ms/a.duration : 0);
      times.forEach((d,i)=>{
        const v = curves[i].getInterpolation(d ? Math.min(1,ms/d) : 1);
        const expected = start[i]+(Number(enter)-start[i])*v;
        assert.ok(Math.abs(frame[i]-expected)<1e-7, labels[i]+' at '+ms+' ms');
      });
    }
    return a;
  }
  const zero = [0,0,0], one = [1,1,1];
  check(false, one, one);
  check(false, zero, zero);
  check(true, one, zero);
  // CSS reversal from the previous eased progress, including a second reversal.
  let enter = true, start = zero, factors = one;
  for (const elapsed of [40,20,15,25,80]) {
    const a = check(enter,start,factors);
    const t = elapsed/a.duration;
    if (enter) {
      // A replacement inherits both the baseline and the current fraction.
      const [motion,alpha,dim] = a.at(t);
      const [startMotion,startAlpha,startDim] = start;
      const [seek,...baseline] = resume({openingFraction:t,startMotion,startAlpha,startDim},
        motion,dim,{getAlpha:()=>alpha});
      const swap = animate(move,fade,true,...baseline);
      assert.deepEqual(swap.at(seek),a.at(t));
      assert.deepEqual(swap.at((t+1)/2),a.at((t+1)/2));
    }
    factors = factors.map((f,i)=>1-f + f*curves[i].getInterpolation(Math.min(1,elapsed/(full[i]*f))));
    start = a.at(t);
    enter = !enter;
  }
  check(enter,start,factors);
  // Opacity may already have settled when motion is reversed.
  const late = check(true,zero,one).at(220/240);
  check(false,late,late);
}

verify(popup);
assert.throws(() => verify(popup.replace('phase(elapsed, dimMs)', 'phase(elapsed, moveMs)').replace(
  'FADE.getInterpolation(phase(elapsed, moveMs))','MOVE.getInterpolation(phase(elapsed, moveMs))')), /widget dimming/);
assert.throws(() => verify(popup.replace('phase(elapsed, dimMs)', 'phase(elapsed, fadeMs)')), /widget dimming/);
assert.throws(() => verify(popup.replace('setCurrentFraction(openingFraction)', 'setCurrentFraction(0)')));
for (const key of ['startMotion', 'startAlpha', 'startDim'])
  assert.throws(() => verify(popup.replace('Math.abs(target - '+key+')','1')), /duration/);
assert.throws(() => verify(popup.replace('previous.startDim','dim')));

// The HTML grow and shrink handles fade independently of the card bounds.
assert.match(html, /\.hv-pop-grow,\.hv-pop-shrink\s*\{[^}]*transition:opacity \.2s ease/);
function verifyHandles(source) {
  const toggle = source.slice(source.indexOf('private void toggleWidth()'), source.indexOf('private static void fadeResize'));
  const fade = source.slice(source.indexOf('private static void fadeResize'), source.indexOf('private void styleResize'));
  assert.match(toggle, /resize = inactiveResize;\s*inactiveResize = outgoing;/);
  assert.match(toggle, /position\(\);\s*fadeResize\(outgoing, false\);\s*fadeResize\(resize, true\);/);
  assert.match(fade, /button\.animate\(\)\.cancel\(\)/);
  assert.match(fade, /button\.setClickable\(active\);\s*button\.setEnabled\(active\);/);
  assert.match(fade, /setContentDescription\(active \? "Alternar largura" : null\)/);
  assert.match(fade, /alpha\(target\)\.setDuration\(duration\)\.setInterpolator\(FADE\)/);
  assert.match(source, /if \(resize != null && inactiveResize == null\) resize.setAlpha\(alpha\)/);
  const timing = fade.match(/float target = [^;]+;\s*int duration = [^;]+;/)[0];
  const duration = new Function('active','button',timing.replace('float ','const ').replace('int ','const ')+
    'return duration;');
  for (const active of [true,false]) {
    for (const ms of [0,40,100,190,200]) {
      const amount = curve(.25,.1,.25,1).getInterpolation(ms/200);
      // Reversing either handle at the same time must give the same remaining duration.
      const getAlpha = () => active ? 1-amount : amount;
      assert.equal(duration(active,{getAlpha}),Math.round(200*amount));
    }
  }
}
verifyHandles(popup);
assert.throws(() => verifyHandles(popup.replace('Math.abs(target - button.getAlpha())','1')));
assert.throws(() => verifyHandles(popup.replace('button.setClickable(active)','button.setClickable(true)')));
assert.throws(() => verifyHandles(popup.replace('fadeResize(outgoing, false)','fadeResize(outgoing, true)')));
