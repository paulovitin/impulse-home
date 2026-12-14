// Replay the choices made in the Android gesture capture against the original
// WebView handlers. Each route gets a fresh model. Nothing here controls a device.
import assert from 'node:assert/strict';

function alternateGestures(name, {app, calls, ctx}) {
  const windows = states => app._applyCarWindows('{' + states.split('').join(',') + '}');
  const glass = corner => app._toggleHotspotWindow(corner);
  const all = action => app._setAllStatusWindows(action);
  const sliders = () => {
    app._setVehicleOpeningLevel('sunroof', 25);
    app._setVehicleOpeningLevel('curtain', 50);
  };
  const choose = (category, label) => {
    const group = ctx.CAR_MODE_GROUPS.find(g => g.label === category);
    app._setCarMode(group.stateKey, group.key, group.options.find(o => o.label === label).value);
  };
  const write = (field, value) => app._climWrite(field, value);
  const slide = (field, value) => {
    app._climStage(field, value, true);
    app._climRelease(field);
  };
  Object.assign(app._climModel(), {power:true, driver:22, pass:22, fan:3, ventMax:3});
  windows('1111');
  switch (name) {
    case 'variants':
      for (const mode of ['Eco','Normal','Esportivo','Neve','Areia','Lama','AWD']) choose('DRIVE', mode);
      for (const mode of ['HEV','EVP','EV']) choose('EV', mode);
      for (const level of ['Baixo','Alto']) choose('REGEN', level);
      for (const value of ['0','1']) app._setCarMode(ctx.CAR_MODE_ESP.stateKey, ctx.CAR_MODE_ESP.key, value);
      app._setOnePedal(true);
      app._cycleRegenMode();
      for (let mode=0; mode<4; mode++) write('blower', mode);
      slide('fan', 4);
      slide('fan', 3);
      for (const zone of ['driver','pass']) {
        slide(zone, 22.5);
        slide(zone, 22);
      }
      for (const seat of ['ventD','ventP']) {
        for (let i=0; i<4; i++) write(seat, ((app._climView()[seat] || 0) + 1) % (app._climView().ventMax + 1));
      }
      for (const key of ['ac','auto','sync','recirc','front','rear','anion','aqs',
                         'autoDefrost','limit','maxAcUnlock','ventWithAc']) write(key, false);
      for (let curve=1; curve<=3; curve++) write('comfort', curve);
      write('power', false);
      app._climPowerOn();
      write('power', false);
      delete app._climPend.fan;
      app._climModel().fan = 0;
      app._climPowerOn();
      break;
    case 'modes':
      for (let size=0; size<6; size++) {
        choose('DRIVE', size ? 'Neve' : 'Eco');
        choose('EV', 'EVP');
        choose('REGEN', 'Alto');
      }
      break;
    case 'rail':
      Object.assign(app.state, {carDriveMode:'0', carEvMode:'0', carRegenMode:'0'});
      app._cycleDriveRoadMode();
      app._cycleCarMode(1);
      app._cycleRegenMode();
      write('power', false);
      app._climPowerOn();
      break;
    case 'air':
      for (let size=0; size<4; size++) {
        write('ac', true);
        if (size) slide('fan', 4);
        write('power', false);
      }
      break;
    case 'settings':
      app.toggleSunroofCurtain();
      app.toggleSunroofCurtain();
      all('open');
      break;
    case 'stale':
      glass('fl');
      glass('fl');
      windows('0111');
      all('open');
      all('close');
      windows('2111');
      glass('fl');
      glass('fl');
      windows('1111');
      all('open');
      windows('2222');
      all('close');
      break;
    case 'widget':
      glass('fl');
      windows('2111');
      all('close');
      windows('1111');
      all('open');
      windows('2222');
      all('close');
      windows('1111');
      sliders();
      glass('fr');
      windows('1211');
      all('close');
      app._toggleStatusTrunk();
      break;
    case 'hot':
      sliders();
      for (const corner of ['fl','fr','rl','rr']) glass(corner);
      app._toggleStatusTrunk();
      break;
    default: assert.fail('Unknown scenario ' + name);
  }
  return calls;
}

// Successful gestures per route and the zero-based positions of two-message
// gestures (roof + shade, exiting one-pedal mode, power on with missing fan).
const routes = {
  all:[37,7,8], variants:[53,15,52], settings:[3,0,1], stale:[4], rail:[5],
  widget:[9], hot:[7], air:[11], modes:[18],
};

const api = [
  'car.ev_setting.power_reserve_config=0', 'car.ev_setting.charge_soc_target_config=0',
  'car.hvac.heating_enable=0', 'toggle_doors_all=', 'toggle_door_fl=', 'toggle_door_fr=',
  'toggle_door_rl=', 'toggle_door_rr=', 'toggle_windows=', 'toggle_sunroof=', 'toggle_curtain=',
];

export function exerciseGestures(webSession, reference, capture) {
  const extra = [];
  const distinct = new Set();
  if (capture) {
    assert.deepEqual(Object.keys(capture.groups).sort(), Object.keys(routes).sort());
    assert.deepEqual(capture.reference, Object.fromEntries(reference), 'Dashboard command summary');
  }
  for (const [name, [count, ...paired]] of Object.entries(routes)) {
    const calls = name === 'all' ? reference : alternateGestures(name, webSession());
    const expected = calls.map(pair => pair.join('='));
    assert.equal(calls.length, count + paired.length, name);
    for (const message of expected) distinct.add(message);
    if (name !== 'all') extra.push(...calls);
    if (!capture) continue;
    const {latency, touches} = capture.groups[name];
    assert.equal(touches.length, count, 'Gesture count in ' + name);
    assert.deepEqual(latency.map(row => row.key), expected, 'Receiver sequence in ' + name);
    for (const {key, ui, wire, toReceiver} of latency) {
      assert.ok([ui, wire, toReceiver].every(ms => Number.isFinite(ms) && ms >= 0), key);
      // Each of the three durations is independently rounded to microseconds.
      assert.ok(Math.abs(toReceiver - ui - wire) < 0.0015, 'Inconsistent delivery time for ' + key);
    }
    let start = 0;
    for (const [index, tap] of touches.entries()) {
      const end = start + (paired.includes(index) ? 2 : 1);
      assert.deepEqual(tap.comandos, expected.slice(start, end), name + ' gesture ' + index);
      start = end;
    }
  }
  assert.equal(distinct.size, 81);
  assert.equal(reference.length + extra.length, 153);
  if (capture) {
    assert.deepEqual(capture.api, api);
    console.log('Matched 147 gestures, 153 deliveries and 11 API commands');
  }
  return extra;
}

// The isolated receiver writes a receipt, then publishes simulated vehicle
// telemetry. The launcher independently records the value it actually read.
export function checkVehicleFeedback(reference, feedback) {
  const windows = states => 'car.basic.window_status={' + [...states].join(',') + '}';
  const doors = states => 'car.basic.door_status={' + [...states].join(',') + '}';
  const roof = 'car.basic.sunroof_status=';
  const shade = 'car.basic.sunshade_status=';
  const commands = reference.map(pair => pair.join('='));
  const {dashboard, direct, race} = feedback;
  function checkRoute(route, expected, replies, moving) {
    assert.deepEqual(route.commands, expected, 'Receiver delivery order');
    assert.deepEqual(route.moving, moving, 'Intermediate window signals');
    assert.deepEqual(route.published, replies, 'Simulated vehicle replies');
    assert.deepEqual(route.observed, replies, 'Confirmed launcher readings');
    assert.equal(route.deliveryMs.length, expected.length);
    assert.ok(route.deliveryMs.every(ms => Number.isFinite(ms) && ms >= 0));
  }
  const [count, ...paired] = routes.all;
  assert.deepEqual(dashboard.sendsPerTouch,
    Array.from({length: count}, (_, i) => paired.includes(i) ? 2 : 1));
  checkRoute(dashboard, commands, [
    ...['2111', '2211', '2221', '2222', '1111', '2222'].map(windows),
    doors('000001'), shade + 100, roof + 100, shade + 0, roof + 0, roof + 25, shade + 50,
    ...commands.slice(13),
  ], ['0111', '2011', '2201', '2220', '0000', '0000'].map(windows));
  checkRoute(direct, api, [
    ...api.slice(0, 3), ...['111100', '011100', '001100', '000100', '000000'].map(doors),
    windows('2222'), roof + 100, shade + 100,
  ], [windows('0000')]);

  const glass = [0, 1, 2, 3].map(i => 'status:glass:' + i);
  const open = id => id + ' ABRIR enabled=true';
  const close = id => id + ' FECHAR enabled=true';
  assert.deepEqual(dashboard.states, [
    ...glass.flatMap(id => [open(id), id + ' MOVENDO… enabled=false', close(id)]),
    ...glass.map(open), ...glass.map(close),
  ], 'Window controls during individual and group movements');
  const controls = [...glass, 'roofGroup', 'trunk', 'vent', 'half'];
  assert.deepEqual(race.cancelled, controls.flatMap(id => [id + ' beforeUp', id + ' beforeClick']));
  assert.deepEqual(race.delivered, commands.slice(0, 4), 'Only stable touches may reach the receiver');
  console.log('Matched 39 dashboard and 11 API replies, 20 window states and 16 cancelled touches');
}

// Older nine-route captures predate the supplementary receiver scenarios.
// Compare the actual deliveries as well as the counts when a scenario is present.
export function checkReceiverTraces(report, pedal) {
  assert.deepEqual(report.commands.groups.stale.states, [
    'status:glass:0 ABRIR enabled=true',
    'status:glass:0 MOVENDO… enabled=false',
    'status:glass:0 MOVENDO… enabled=false',
    'status:glass:1 FECHAR enabled=true',
    'status:glass:0 INDISPONÍVEL enabled=false',
    'status:glass:0 FECHAR enabled=true',
    'status:glass:0 ABRIR enabled=true',
    'status:glass:3 MOVENDO… enabled=false',
    'status:glass:0 ABRIR enabled=true',
  ], 'Window availability during delayed feedback');

  const windows = ['fl', 'fr', 'rl', 'rr'].map(c => 'command=toggle_window_' + c + ' value=null');
  const ac = 'key=car.hvac.ac_enable value=1';
  const hasWindowChecks = 'windowChecks' in report || 'pedalRecovery' in report;
  const hasRetry = hasWindowChecks || 'noEcho' in report;
  if (hasRetry || 'channels' in report || 'live' in report) {
    const channels = ['NO_RECEIVERS', 'BODY_ONLY', 'DATA_ONLY', 'ALLOWED'].map((access, i) => {
      const body = Boolean(i & 1), data = Boolean(i & 2);
      const received = [];
      if (body) received.push(windows[0]);
      if (data) received.push(ac);
      return {access, body, data, gestures:2, received};
    });
    assert.deepEqual(report.channels, channels, 'Delivery with each receiver configuration');
    const sequence = [3, 1, 0, 2, 3].map(i => channels[i]);
    assert.deepEqual(report.live, {
      session: sequence.map(c => c.access), gestures:10, blocked:4, stagedDiscarded:1,
      delivered: sequence.flatMap(c => c.received),
    }, 'A receiver change must discard pending writes and preserve allowed requests');
  }
  if (hasRetry) {
    assert.ok(report.noEcho, 'Missing retry trace');
    const {delayMs, ...requests} = report.noEcho;
    const fan = 'key=car.hvac.fan_speed value=';
    assert.deepEqual(requests, {
      gestures:4, retries:1, confirmed:2, expired:1, cancelled:1,
      delivered:[fan + '4', fan + '4', fan + '5', ac, 'key=car.hvac.ac_enable value=0'],
    }, 'Only the first unconfirmed fan request may repeat');
    assert.ok(Number.isFinite(delayMs) && delayMs >= 1900 && delayMs <= 3200, 'Fan retry time');
  }
  if (hasWindowChecks) {
    assert.ok(report.windowChecks, 'Missing window traces');
    const {changing, accessibility} = report.windowChecks;
    assert.deepEqual([changing.beforeUp, changing.beforeClick, changing.stableGestures], [4, 4, 4]);
    if ('openingChanges' in changing || 'openingCancelled' in changing) {
      assert.deepEqual(changing.openingChanges, ['roofGroup', 'trunk', 'sunroof', 'curtain']);
      assert.equal(changing.openingCancelled, 2 * changing.openingChanges.length,
        'Cancel changed opening targets both before release and before the posted click');
    }
    assert.deepEqual(changing.delivered, windows, 'Only stable window touches may send commands');
    assert.equal(accessibility.actions, 8);
    assert.deepEqual(accessibility.delivered, [...windows, ...windows], 'Window accessibility actions');
    assert.deepEqual(report.pedalRecovery, pedal, 'Recovery after leaving one-pedal mode');
  }
}
