/*
 * TripKit: the one trip model and its pure helpers (docs/features/trips-and-recordings.md,
 * "Shared pieces"). ENERGIA, the trip player, Gravações and the phone web app all read a trip
 * through here, so a sum or a colour band is written once.
 *
 * Plain page code: no car bridge, no DOM, no state. Loaded as a classic script before the page
 * (window.TripKit) and by node tests (module.exports). Copied to the car as-is, not downleveled,
 * so it stays within Chrome 69: no optional chaining, no ??, no class fields, no globalThis.
 */
(function (root, factory) {
  var kit = factory();
  if (typeof module === 'object' && module.exports) module.exports = kit;
  if (root) root.TripKit = kit;
}(typeof window !== 'undefined' ? window : (typeof self !== 'undefined' ? self : null), function () {
  'use strict';

  function num(v) {
    return v == null || v === '' ? NaN : Number(v);
  }

  // ── KPIs ─────────────────────────────────────────────────────────────────

  /** The prices a trip is costed at until the driver sets their own (R$/L, R$/kWh): the car's H6_DEFAULT_ENERGY_PRICES, for the PC viewer. */
  var DEFAULT_PRICES = { fuel: 6.29, kwh: 0.95 };

  /**
   * What the trip cost at the prices then: {fuel, ev, total, perKm}, or null with no price at all.
   * A missing price reads as NaN for its part and 0 in the total, as ENERGIA always showed it.
   */
  function cost(t, fuelPrice, kwhPrice) {
    var pf = num(fuelPrice);
    var pk = num(kwhPrice);
    if (!isFinite(pf) && !isFinite(pk)) return null;
    var fuel = (Number(t.fuelL) || 0) * (isFinite(pf) ? pf : 0);
    var ev = Math.max(0, (Number(t.kwhOut) || 0) - (Number(t.kwhIn) || 0)) * (isFinite(pk) ? pk : 0);
    var km = Number(t.km) || 0;
    return { fuel: isFinite(pf) ? fuel : NaN, ev: isFinite(pk) ? ev : NaN, total: fuel + ev, perKm: km >= 0.5 ? (fuel + ev) / km : NaN };
  }

  /** km per litre over the whole trip (EV km included); NaN under 0.05 L. */
  function kmPerL(t) {
    var fuelL = Number(t.fuelL) || 0;
    return fuelL >= 0.05 && Number(t.km) > 0 ? Number(t.km) / fuelL : NaN;
  }

  /**
   * The numbers every trip screen shows, from a trip summary (TripStore.summaryJson) and the
   * prices in force when it started ({fuel, kwh}, per litre and per kWh; either may be missing).
   */
  function kpis(t, prices) {
    if (!t) return null;
    var km = Number(t.km) || 0;
    var dist = t.kmIntegrated != null && isFinite(num(t.kmIntegrated)) ? num(t.kmIntegrated) : km;
    var driveMs = Number(t.driveMs) || 0;
    var idleMs = Number(t.idleMs) || 0;
    var fuelL = Number(t.fuelL) || 0;
    var kwhOut = Number(t.kwhOut) || 0;
    var kwhIn = Number(t.kwhIn) || 0;
    var evKm = Number(t.evKm) || 0;
    var kml = kmPerL(t);
    var p = prices || {};
    return {
      km: km,
      durationMs: driveMs + idleMs,
      driveMs: driveMs,
      avgKmh: driveMs > 0 && dist > 0 ? dist / (driveMs / 3600000) : NaN,
      maxKmh: Number(t.maxKmh) > 0 ? Number(t.maxKmh) : NaN,
      fuelL: fuelL,
      kmPerL: kml,
      lPer100: isFinite(kml) ? 100 / kml : NaN,
      kwhOut: kwhOut,
      kwhIn: kwhIn,
      kwhPer100: t.kwhPer100Km != null && isFinite(num(t.kwhPer100Km)) ? num(t.kwhPer100Km)
        : (km >= 0.5 ? Math.max(0, kwhOut - kwhIn) * 100 / km : NaN),
      evKm: evKm,
      evShare: t.evShare != null && isFinite(num(t.evShare)) ? num(t.evShare) : (km > 0 ? Math.min(1, evKm / km) : NaN),
      cost: cost(t, p.fuel, p.kwh),
    };
  }

  // ── The trip model ───────────────────────────────────────────────────────

  /**
   * Channels the chart and the map read: each a series {t: [ms], v: []}, t ascending.
   * Point rows: [t, lat, lon, alt, kmh, kw, fuelMode, fuelRate, ice, km] (TripStore.tripJson).
   * Route rows: [lat, lon, kmh, kw, fuelMode, fuelRate, alt, t, road] (kept forever).
   * Clip series: RecordingTelemetry keys (spd, rpm, soc, fuel, lat, lon, hvA, hvV, ...).
   */
  var CHANNELS = ['kmh', 'kw', 'rpm', 'fuelMode', 'fuelRate', 'soc', 'fuelPct', 'alt', 'lat', 'lon', 'km'];
  var POINT_COL = { lat: 1, lon: 2, alt: 3, kmh: 4, kw: 5, fuelMode: 6, fuelRate: 7, km: 9 };
  var ROUTE_COL = { lat: 0, lon: 1, kmh: 2, kw: 3, fuelMode: 4, fuelRate: 5, alt: 6 };
  var CLIP_KEY = { kmh: 'spd', rpm: 'rpm', soc: 'soc', fuelPct: 'fuel', lat: 'lat', lon: 'lon', kw: 'kw' };

  function series() {
    return { t: [], v: [] };
  }

  /** Battery kW from pack current and voltage, one value per current record (+ out, - regen). */
  function clipKw(s) {
    var a = s.hvA;
    var u = s.hvV;
    if (!a || !u || !a.t || !a.t.length || !u.t || !u.t.length) return null;
    var out = series();
    for (var i = 0; i < a.t.length; i++) {
      var v = num(valueAt(u, a.t[i])) * num(a.v[i]) / 1000;
      if (isFinite(v)) {
        out.t.push(a.t[i]);
        out.v.push(Math.round(v * 10) / 10);
      }
    }
    return out;
  }

  /** Index of the last t <= ms in a sorted array, -1 if none. */
  function indexAt(t, ms) {
    var lo = 0;
    var hi = t.length - 1;
    var found = -1;
    while (lo <= hi) {
      var mid = (lo + hi) >> 1;
      if (t[mid] <= ms) {
        found = mid;
        lo = mid + 1;
      } else hi = mid - 1;
    }
    return found;
  }

  /** The value held at ms: the newest sample not after it; before the first, the first. */
  function valueAt(s, ms) {
    if (!s || !s.t || !s.t.length) return null;
    var i = indexAt(s.t, ms);
    return s.v[i < 0 ? 0 : i];
  }

  /**
   * One trip, from whatever is kept of it:
   *   trip   the summary (startMs, endMs, km, ...)
   *   points per-second rows while the trip is among the last 30
   *   route  the compact route, kept forever
   *   clips  [{start, end, series}] clip telemetry, for the stretches with video
   * For each channel and moment the best source wins: a clip's own telemetry inside its video,
   * the per-second points elsewhere, the compact route when no points are left. Returns
   * {start, end, channels: {name: {t, v}}, source: {name: 'points', 'route', 'clip', 'points+clip' or ''},
   * video: [[s, e]]}.
   */
  function model(src) {
    var trip = src.trip || {};
    var points = src.points || [];
    var route = src.route || [];
    var clips = (src.clips || []).filter(function (c) { return c && c.series && c.end > c.start; })
      .slice().sort(function (a, b) { return a.start - b.start; });
    var start = num(trip.startMs);
    var end = num(trip.endMs);
    var channels = {};
    var source = {};
    var base = points.length >= 2 ? 'points' : 'route';
    CHANNELS.forEach(function (name) {
      var s = series();
      if (base === 'points') {
        var pc = POINT_COL[name];
        if (pc != null) points.forEach(function (p) {
          var v = num(p[pc]);
          if (p[0] != null && isFinite(v)) { s.t.push(Number(p[0])); s.v.push(v); }
        });
      } else {
        var rc = ROUTE_COL[name];
        if (rc != null) route.forEach(function (r) {
          var v = num(r[rc]);
          if (r[7] != null && isFinite(v)) { s.t.push(Number(r[7])); s.v.push(v); }
        });
      }
      source[name] = s.t.length ? base : '';
      // Inside each clip's span its own telemetry replaces the base, where the clip has the channel.
      clips.forEach(function (c) {
        var cs = name === 'kw' ? (c.series.kw || clipKw(c.series)) : c.series[CLIP_KEY[name]];
        if (!CLIP_KEY[name] || !cs || !cs.t || !cs.t.length) return;
        var out = series();
        var i = 0;
        for (; i < s.t.length && s.t[i] < c.start; i++) { out.t.push(s.t[i]); out.v.push(s.v[i]); }
        for (var k = 0; k < cs.t.length; k++) {
          var v = num(cs.v[k]);
          var t = Number(cs.t[k]);
          if (t >= c.start && t <= c.end && isFinite(v)) { out.t.push(t); out.v.push(v); }
        }
        for (; i < s.t.length; i++) if (s.t[i] > c.end) { out.t.push(s.t[i]); out.v.push(s.v[i]); }
        s = out;
        if (source[name].indexOf('clip') < 0) source[name] = source[name] ? source[name] + '+clip' : 'clip';
      });
      channels[name] = s;
    });
    if (!isFinite(start)) start = firstTime(channels);
    if (!isFinite(end)) end = lastTime(channels);
    return {
      start: start,
      end: end,
      channels: channels,
      source: source,
      video: clips.map(function (c) { return [Math.max(c.start, start), Math.min(c.end, end)]; })
        .filter(function (v) { return v[1] > v[0]; }),
    };
  }

  function firstTime(channels) {
    var m = Infinity;
    Object.keys(channels).forEach(function (k) { if (channels[k].t.length) m = Math.min(m, channels[k].t[0]); });
    return m;
  }

  function lastTime(channels) {
    var m = -Infinity;
    Object.keys(channels).forEach(function (k) {
      var t = channels[k].t;
      if (t.length) m = Math.max(m, t[t.length - 1]);
    });
    return m;
  }

  /** Whether a moment of the trip has video, for the purple bands and the player's gaps. */
  function hasVideo(m, ms) {
    for (var i = 0; i < m.video.length; i++) if (ms >= m.video[i][0] && ms < m.video[i][1]) return true;
    return false;
  }

  /** Every channel's value at ms: what the panel shows for the cursor. */
  function sample(m, ms) {
    var out = {};
    Object.keys(m.channels).forEach(function (k) {
      var v = valueAt(m.channels[k], ms);
      out[k] = v == null ? NaN : Number(v);
    });
    return out;
  }

  // ── Route colour bands ───────────────────────────────────────────────────

  /**
   * The route split into runs of one colour band for a metric (speed, ev, fuel, alt, road), with
   * the legend. Route rows as above. Same bands as ENERGIA's _energyRouteSegments, which
   * scripts/test-trip-kit.mjs holds this to until ENERGIA reads it from here.
   */
  function routeSegments(route, metric, units) {
    var kml = !units || units.fuel !== 'l100';
    var kmkwh = !!units && units.ev === 'kmkwh';
    var legend;
    var band;
    if (metric === 'ev') {
      legend = kmkwh
        ? [['b0', 'REGEN.'], ['b1', '> 10 km/kWh'], ['b2', '5–10'], ['b3', '2.9–5'], ['b4', '< 2.9 km/kWh']]
        : [['b0', 'REGEN.'], ['b1', '< 10 kWh/100'], ['b2', '10–20'], ['b3', '20–35'], ['b4', '> 35 kWh/100']];
      band = function (p) {
        var kmh = Number(p[2]);
        var kw = p[3] == null ? NaN : Number(p[3]);
        if (!isFinite(kw)) return 'none';
        if (kw < 0) return 'b0';
        if (!(kmh >= 10)) return 'none';
        var v = kw * 100 / kmh;
        return v < 10 ? 'b1' : (v < 20 ? 'b2' : (v < 35 ? 'b3' : 'b4'));
      };
    } else if (metric === 'fuel') {
      legend = kml
        ? [['b1', '> 20 km/L'], ['b2', '12.5–20'], ['b3', '8.3–12.5'], ['b4', '< 8.3 km/L']]
        : [['b1', '< 5 L/100'], ['b2', '5–8'], ['b3', '8–12'], ['b4', '> 12 L/100']];
      band = function (p) {
        var mode = Number(p[4]);
        var rate = p[5] == null ? NaN : Number(p[5]);
        if (mode === 4) return 'b3';
        if (mode !== 1 || !(rate > 0)) return '';
        return rate < 5 ? 'b1' : (rate < 8 ? 'b2' : (rate < 12 ? 'b3' : 'b4'));
      };
    } else if (metric === 'alt') {
      var lo = Infinity;
      var hi = -Infinity;
      (route || []).forEach(function (p) {
        var a = p && p[6] != null ? Number(p[6]) : NaN;
        if (isFinite(a)) {
          lo = Math.min(lo, a);
          hi = Math.max(hi, a);
        }
      });
      var has = isFinite(lo);
      var flat = has && hi - lo < 5;
      var cut = function (k) { return Math.round(lo + (hi - lo) * k / 5); };
      legend = !has ? [['none', 'sem altitude']]
        : (flat ? [['b2', Math.round((lo + hi) / 2) + ' m']]
          : [['b0', '< ' + cut(1) + ' m'], ['b1', cut(1) + '–' + cut(2)], ['b2', cut(2) + '–' + cut(3)], ['b3', cut(3) + '–' + cut(4)], ['b4', '> ' + cut(4) + ' m']]);
      band = function (p) {
        var a = p[6] == null ? NaN : Number(p[6]);
        if (!has || !isFinite(a)) return 'none';
        if (flat) return 'b2';
        return 'b' + Math.min(4, Math.floor((a - lo) / (hi - lo) * 5));
      };
    } else if (metric === 'road') {
      var known = (route || []).some(function (p) { return p && p[8] != null; });
      legend = !(route || []).length || known ? [['b1', 'CIDADE'], ['b3', 'ESTRADA']] : [['none', 'sem dados de via']];
      band = function (p) { return p[8] == null ? 'none' : (p[8] ? 'b3' : 'b1'); };
    } else {
      legend = [['b0', '< 30 km/h'], ['b1', '30–60'], ['b2', '60–90'], ['b3', '90–110'], ['b4', '> 110 km/h']];
      band = function (p) {
        var kmh = p[2] == null ? NaN : Number(p[2]);
        if (!isFinite(kmh)) return 'none';
        return kmh < 30 ? 'b0' : (kmh < 60 ? 'b1' : (kmh < 90 ? 'b2' : (kmh < 110 ? 'b3' : 'b4')));
      };
    }
    var segments = [];
    var cur = null;
    var list = route || [];
    for (var i = 1; i < list.length; i++) {
      var a = list[i - 1];
      var b = list[i];
      if (!a || !b || a[0] == null || b[0] == null) {
        cur = null;
        continue;
      }
      var cls = band(b);
      if (!cls) {
        cur = null;
        continue;
      }
      if (cur && cur.cls === cls) {
        cur.pts.push([b[0], b[1]]);
      } else {
        cur = { cls: cls, pts: [[a[0], a[1]], [b[0], b[1]]] };
        segments.push(cur);
      }
    }
    return { segments: segments, legend: legend.map(function (l) { return { cls: l[0], label: l[1] }; }) };
  }

  // ── The trip chart (decisions 4 and 12 of trips-and-recordings.md) ──────────────────────────
  // One wide chart with toggle chips, each line on its own scale; the first chip chosen also
  // colours the route on the map. Pure: data in, numbers and a canvas drawing out.

  /** The chips, in the order shown. {@code key}: the player's series; {@code read}: its values. */
  var CHART_LINES = [
    { id: 'spd', label: 'Velocidade', unit: 'km/h', color: '#e8edf2', key: 'spd', floor: 0, step: 20,
      ramp: ['#378ADD', '#5DCAA5', '#FAC775', '#EF9F27', '#E24B4A'] },
    { id: 'kw', label: 'Potência', unit: 'kW', color: '#5DCAA5', key: 'kw', step: 10, zero: true,
      ramp: ['#5DCAA5', '#9FE1CB', '#FAC775', '#EF9F27', '#E24B4A'] },
    { id: 'rpm', label: 'RPM', unit: 'rpm', color: '#F0997B', key: 'rpm', floor: 0, step: 1000,
      ramp: ['#378ADD', '#5DCAA5', '#FAC775', '#EF9F27', '#E24B4A'] },
    { id: 'cons', label: 'Consumo', unit: 'L/100 km', color: '#EF9F27', key: 'fuelI', floor: 0, step: 5, read: 'fuelRunning',
      ramp: ['#5DCAA5', '#9FE1CB', '#FAC775', '#EF9F27', '#E24B4A'] },
    { id: 'fuel', label: 'Tanque', unit: '%', color: '#ED93B1', key: 'fuel', floor: 0, step: 10, pct: true,
      ramp: ['#E24B4A', '#EF9F27', '#FAC775', '#9FE1CB', '#5DCAA5'] },
    { id: 'soc', label: 'Bateria', unit: '%', color: '#378ADD', key: 'soc', floor: 0, step: 10, pct: true,
      ramp: ['#E24B4A', '#EF9F27', '#FAC775', '#9FE1CB', '#5DCAA5'] },
  ];
  var MAX_CHART_LINES = 3;

  function chartLine(id) {
    for (var i = 0; i < CHART_LINES.length; i++) if (CHART_LINES[i].id === id) return CHART_LINES[i];
    return null;
  }

  /**
   * One value as the chart reads it; NaN: not a value (the car's -1 sentinels, a percentage out of
   * range, an idle fuel rate where L/100 km is drawn).
   */
  function chartValue(def, raw) {
    if (def.read === 'fuelRunning') {
      // {metric,value}: metric 1 is L/100 km while running, 4 an idle rate in L/h (TripSignals).
      var m = /^\s*\{\s*([-\d.]+)\s*,\s*([-\d.eE+]+)\s*\}\s*$/.exec(String(raw));
      if (m) return +m[1] === 1 && +m[2] >= 0 && +m[2] < 100 ? +m[2] : NaN;
      var bare = num(raw);
      return bare >= 0 && bare < 100 ? bare : NaN;
    }
    var v = num(raw);
    if (!isFinite(v)) return NaN;
    if (def.pct && (v < 0 || v > 100)) return NaN;
    if (def.floor != null && v < def.floor) return NaN;
    return v;
  }

  /** {t, v} of numbers (NaN breaks the line), or null when the trip has no value at all. */
  function chartSeries(def, s) {
    if (!def || !s || !s.t || !s.t.length) return null;
    var out = { t: [], v: [] };
    var any = false;
    for (var i = 0; i < s.t.length; i++) {
      var v = chartValue(def, s.v[i]);
      if (isFinite(v)) any = true;
      out.t.push(+s.t[i]);
      out.v.push(v);
    }
    return any ? out : null;
  }

  /** Electric use is averaged over this long: power over speed at one instant jumps about. */
  var NOW_WINDOW_MS = 10000;

  /**
   * Time-weighted mean of a held series over [from, to]; NaN when nothing was known. A step as
   * the car reports changes: each value counts until the next one.
   */
  function meanOver(s, from, to) {
    if (!s || !s.t || !s.t.length || !(to > from)) return NaN;
    var sum = 0, dur = 0;
    for (var i = Math.max(0, indexAt(s.t, from)); i < s.t.length && s.t[i] < to; i++) {
      var a = Math.max(from, s.t[i]);
      var b = i + 1 < s.t.length ? Math.min(to, s.t[i + 1]) : to;
      var v = num(s.v[i]);
      if (b <= a || !isFinite(v)) continue;
      sum += v * (b - a);
      dur += b - a;
    }
    return dur > 0 ? sum / dur : NaN;
  }

  /**
   * "Consumo agora" at ms, from the player's series: {kind: 'fuel', value: L/100 km},
   * {kind: 'idle', value: L/h}, {kind: 'ev', value: kWh/100 km, negative while regenerating}, or
   * null when there is nothing to say (standing still with the engine off). The car's own
   * electric figure (evI) is always -1, so that one is battery power over speed.
   */
  function consumptionNow(d, ms) {
    var f = d.fuelI;
    var i = f && f.t && f.t.length ? indexAt(f.t, ms) : -1;
    if (i >= 0) {
      var m = /^\s*\{\s*([-\d.]+)\s*,\s*([-\d.eE+]+)\s*\}\s*$/.exec(String(f.v[i]));
      var mode = m ? Math.round(+m[1]) : 1;
      var rate = m ? +m[2] : num(f.v[i]);
      // The limits of TripSignals.parseFuelInst: above them it is a sentinel, not a rate.
      if (mode === 1 && rate > 0 && rate <= 60) return { kind: 'fuel', value: rate };
      if (mode === 4 && rate > 0 && rate <= 10) return { kind: 'idle', value: rate };
    }
    var from = Math.max(0, ms - NOW_WINDOW_MS);
    var kmh = meanOver(d.spd, from, ms);
    var kw = meanOver(d.kw, from, ms);
    if (!(kmh >= 5) || !isFinite(kw)) return null;
    return { kind: 'ev', value: kw / kmh * 100 };
  }

  /** Not kept from a clip's log: big (nav, tpms), not shown (the accelerometer), or warning lamps. As RecordingTelemetry.SKIP. */
  var TLM_SKIP = { nav: 1, tpms: 1, ax: 1, ay: 1, az: 1, alt: 1 };

  /**
   * One clip's telemetry log (TelemetryEncoder's text: "H6TLM 1 <epoch> <name>", then "<dt> <id>
   * <value>" lines) added to {@code out} ({id: {t, v}}, values as text), each record at the clip's
   * place on the timeline: {@code offset} plus its own time. The web twin of
   * RecordingTelemetry.addClip, which the car's player uses: the same shift, end and skips.
   */
  function addTlm(out, text, offset, clipStart, lengthMs) {
    var lines = String(text || '').split('\n');
    var head = lines[0] || '';
    if (head.indexOf('H6TLM ') !== 0) return out;
    var h = head.split(' ');
    var epoch = Number(h[2]);
    // The header's epoch and the clip's may differ by the time it took to open the file.
    var t = isFinite(epoch) && Math.abs(epoch - clipStart) < 10000 ? epoch - clipStart : 0;
    var end = lengthMs + 1000;
    for (var i = 1; i < lines.length; i++) {
      var line = lines[i];
      if (!line || line.charAt(0) === '#') continue;
      var a = line.indexOf(' ');
      var b = a < 0 ? -1 : line.indexOf(' ', a + 1);
      if (b < 0) continue;
      var dt = Number(line.substring(0, a));
      if (!isFinite(dt)) continue;
      t += dt;
      if (t > end) break;
      var id = line.substring(a + 1, b);
      if (TLM_SKIP[id] || id.indexOf('L.') === 0) continue;
      var s = out[id] || (out[id] = series());
      var at = offset + Math.max(0, t);
      var value = line.substring(b + 1);
      var n = s.t.length;
      // The file opens every clip with a snapshot: the same value again is not a change.
      if (n && s.v[n - 1] === value) continue;
      // A clip's records can start a little before the previous clip's last one ended.
      s.t.push(n && at < s.t[n - 1] ? s.t[n - 1] : at);
      s.v.push(value);
    }
    return out;
  }

  /**
   * The trip's own samples where no clip has video, so the panel, map and chart go on between
   * recordings: point rows [t, lat, lon, alt, kmh, kw, fuelMode, fuelRate, ice, km] onto the
   * series as spd, kw, lat, lon and fuelI ("{mode,rate}"), times from {@code tripStart}. The web
   * twin of RecordingTelemetry.addTripPoints; {@code video}: [[from, to]] on the same timeline.
   */
  function addTripPoints(out, points, tripStart, total, video) {
    var cols = { spd: 4, kw: 5, lat: 1, lon: 2 };
    var inside = function (at) {
      for (var k = 0; k < video.length; k++) if (at >= video[k][0] && at < video[k][1]) return true;
      return false;
    };
    ['spd', 'kw', 'lat', 'lon', 'fuelI'].forEach(function (id) {
      var add = [];
      (points || []).forEach(function (p) {
        var at = Number(p[0]) - tripStart;
        if (!(at >= 0 && at <= total) || inside(at)) return;
        var value;
        if (id === 'fuelI') {
          if (p[6] == null || p[7] == null || !isFinite(num(p[6])) || !isFinite(num(p[7]))) return;
          value = '{' + Math.round(num(p[6])) + ',' + Math.round(num(p[7]) * 10) / 10 + '}';
        } else {
          var v = num(p[cols[id]]);
          if (!isFinite(v)) return;
          value = id === 'lat' || id === 'lon' ? v.toFixed(6) : String(Math.round(v * 10) / 10);
        }
        add.push([at, value]);
      });
      if (!add.length) return;
      var old = out[id] || series();
      for (var i = 0; i < old.t.length; i++) add.push([old.t[i], old.v[i]]);
      add.sort(function (x, y) { return x[0] - y[0]; });
      out[id] = { t: add.map(function (q) { return q[0]; }), v: add.map(function (q) { return q[1]; }) };
    });
    return out;
  }

  /** gear_status: 2 D, 3 P, 4 R, any other number N (Impulse's InstrumentProjector2.getGearLabel); '' unknown. */
  function gearLabel(raw) {
    var g = num(raw);
    return g === 2 ? 'D' : g === 3 ? 'P' : g === 4 ? 'R' : isFinite(g) ? 'N' : '';
  }

  /** The power flow's mode ("...|ev") as the panel names it; 'Potência' when there is none. */
  function flowLabel(raw) {
    var mode = String(raw || '').split('|')[1] || '';
    return { ev: 'Elétrico', regen: 'Regenerando', ice: 'Motor', hev: 'Híbrido', hybrid: 'Híbrido' }[mode] || 'Potência';
  }

  /**
   * The player's icons, one source for the car's player and the PC viewer (24x24 strokes, drawn
   * round-capped at width 2). Lamps in the order shown; on, each in its colour, off, faint.
   */
  var PLAYER_LAMPS = [
    { id: 'turnL', label: 'Seta esquerda', color: '#5DCAA5', path: '<path d="M10 6 4 12l6 6M4 12h16"/>' },
    // Blind spot, by side (bsdL / bsdR): the car seen from above with the waves on that side.
    { id: 'bsdL', label: 'Ponto cego esquerdo', color: '#EF9F27', path: '<path d="M15 4h1a3 3 0 0 1 3 3v10a3 3 0 0 1-3 3h-1a3 3 0 0 1-3-3V7a3 3 0 0 1 3-3zM8 8a5 5 0 0 0 0 8M5 6a8 8 0 0 0 0 12"/>' },
    { id: 'lowB', label: 'Farol', color: '#5DCAA5', path: '<path d="M9 7h3a5 5 0 0 1 0 10H9zM3 9h3M3 12h3M3 15h3"/>' },
    { id: 'highB', label: 'Farol alto', color: '#378ADD', path: '<path d="M9 7h3a5 5 0 0 1 0 10H9zM2 8h4M2 12h4M2 16h4"/>' },
    { id: 'hazard', label: 'Pisca-alerta', color: '#E24B4A', path: '<path d="M12 4 21 19H3zM12 10v4M12 17v.5"/>' },
    { id: 'doors', label: 'Porta aberta', color: '#EF9F27', path: '<path d="M5 3h10l4 6v12H5zM15 13h-2"/>' },
    { id: 'fog', label: 'Neblina', color: '#5DCAA5', path: '<path d="M10 7h3a5 5 0 0 1 0 10h-3zM3 9h4M3 12h4M3 15h4M5 6v12"/>' },
    { id: 'bsdR', label: 'Ponto cego direito', color: '#EF9F27', path: '<path d="M8 4h1a3 3 0 0 1 3 3v10a3 3 0 0 1-3 3H8a3 3 0 0 1-3-3V7a3 3 0 0 1 3-3zM16 8a5 5 0 0 1 0 8M19 6a8 8 0 0 1 0 12"/>' },
    { id: 'turnR', label: 'Seta direita', color: '#5DCAA5', path: '<path d="M14 6l6 6-6 6M20 12H4"/>' },
  ];
  /** The gauges' icons: the battery and the tank. */
  var PLAYER_ICONS = {
    soc: '<rect x="3" y="7" width="16" height="10" rx="2"/><path d="M21 11v2M7 10v4M11 10v4"/>',
    fuel: '<path d="M4 20V5a1 1 0 0 1 1-1h8a1 1 0 0 1 1 1v15M3 20h12M4 10h10M14 8h2l3 3v6a1.5 1.5 0 0 1-3 0v-3h-2"/>',
  };

  // ── A trip's figures (VIAGENS → DADOS), shared with the PC trip viewer ─────────────────────

  /**
   * The rows of one trip, grouped (owner, 2026-09-19): trip, then fuel | electric, then cost,
   * Android Auto, settings, city and road. The order is the group order: the car's live repaint
   * walks the rows by position. Values come out formatted by the caller's {@code f}:
   * km(v), duration(ms), fuel(t) and ev(t) (the trip's consumption with its unit, or '—'),
   * pct(share), and optionally money(v), cost(t) (TripKit.cost at the prices then, or null),
   * settings(segments) (AJUSTES rows), split(city, road) ({bar, city, road} or null) and
   * fixed(v, digits) for the decimals (toFixed's point when not given, as the car shows them).
   */
  function tripStats(t, detail, f) {
    if (!t) return [];
    var fixed = f.fixed || function (v, d) { return Number(v).toFixed(d); };
    var dist = t.kmIntegrated != null ? t.kmIntegrated : t.km;
    var avg = t.driveMs > 0 ? dist / (t.driveMs / 3600000) : NaN;
    var allStops = detail ? detail.stops || [] : [];
    var sumOf = function (charge) {
      return allStops.filter(function (sp) { return (sp.kind === 'charge') === charge; })
        .reduce(function (a, sp) { return a + (Number(sp.amount) || 0); }, 0);
    };
    var refuelL = sumOf(false);
    var chargePct = sumOf(true);
    var cost = f.cost ? f.cost(t) : null;
    var rows = [
      { g: 'trip', k: 'DISTÂNCIA', v: f.km(t.km) },
      { g: 'trip', k: 'TEMPO DIRIGINDO', v: f.duration(t.driveMs) },
      { g: 'trip', k: 'VELOC. MÉDIA', v: isFinite(avg) && avg > 0 ? Math.round(avg) + ' km/h' : '—' },
      { g: 'trip', k: 'VELOC. MÁXIMA', v: t.maxKmh > 0 ? Math.round(t.maxKmh) + ' km/h' : '—' },
      { g: 'trip', k: 'SUBIDA', v: isFinite(t.climbM) ? Math.round(t.climbM) + ' m' : '—' },
      // An export's trip carries its refuels and charges under 'stops' (a list), not the count of halts.
      { g: 'trip', k: 'PARADAS', v: t.stops != null && !(t.stops instanceof Array) ? String(t.stops) : '—' },
      { g: 'trip', k: 'ACEL. / FREN. BRUSCAS', v: (t.harshAccel || 0) + ' / ' + (t.harshBrake || 0) },
      { g: 'fuel', k: 'CONSUMO', v: f.fuel(t) },
      { g: 'fuel', k: 'USADO', v: (!isFinite(t.fuelL) || t.fuelL < 0.05) ? '0 L' : fixed(t.fuelL, 2) + ' L' },
    ];
    if (refuelL > 0) rows.push({ g: 'fuel', k: 'ABASTECIDO', v: fixed(refuelL, 1) + ' L' });
    rows.push(
      { g: 'ev', k: 'CONSUMO', v: f.ev(t) },
      { g: 'ev', k: 'USADO', v: isFinite(t.kwhOut) ? fixed(t.kwhOut, 2) + ' kWh' : '0 kWh' },
      { g: 'ev', k: '% ELÉTRICO', v: f.pct(t.evShare) },
      { g: 'ev', k: 'RECUPERADO', v: isFinite(t.kwhIn) ? fixed(t.kwhIn, 2) + ' kWh' : '—' });
    if (chargePct > 0) rows.push({ g: 'ev', k: 'RECARREGADO', v: '+' + Math.round(chargePct) + '% de bateria' });
    if (cost) {
      rows.push(
        { g: 'cost', k: 'COMBUSTÍVEL', v: f.money(cost.fuel) },
        { g: 'cost', k: 'ENERGIA', v: f.money(cost.ev) },
        { g: 'cost', k: 'TOTAL', v: f.money(cost.total) },
        { g: 'cost', k: 'POR KM', v: isFinite(cost.perKm) ? f.money(cost.perKm) + '/km' : '—' });
    }
    if (t.guided) {
      rows.push(
        { g: 'guide', k: 'ANDROID AUTO', v: t.arrived ? 'Chegou ao destino' : 'Navegação encerrada antes' },
        { g: 'guide', k: 'PLANEJADO', v: f.km(t.plannedKm) + ' · ' + f.duration((t.plannedS || 0) * 1000) },
        { g: 'guide', k: 'GUIADO', v: f.km(t.guidedKm) + ' · ' + f.duration((t.guidedS || 0) * 1000) });
    }
    if (f.settings) rows = rows.concat(f.settings(detail ? detail.settingSegments : null));
    // City and road last: a trip's own buckets live, the stored ones once saved.
    var split = f.split ? f.split((detail && detail.city) || t.city, (detail && detail.road) || t.road) : null;
    if (split) {
      [split.city, split.road].forEach(function (c) {
        rows.push({ g: 'split', bar: split.bar, k: c.name + (isFinite(c.pct) ? ' · ' + c.pct + '%' : ''), v: f.km(c.km) + ' · ' + c.fuel });
        rows.push({ g: 'split', bar: split.bar, k: c.name + ' ELÉTRICO', v: c.ev + (isFinite(c.evPct) ? ' · ' + c.evPct + '% EV' : '') });
      });
    }
    return rows;
  }

  /**
   * AJUSTES: one row per stretch of the trip under one combination of drive mode, energy mode
   * and HEV reserve (TripSetting): its distance and what it used, so a result can be put down to
   * a setting. Nothing for a trip recorded before settings were. f: km(v), fuel(kmPerL), ev(kWh/100).
   */
  function settingRows(segments, f) {
    return (segments || []).filter(function (g) { return Number(g.km) >= 0.05; }).map(function (g) {
      var fuel = Number(g.fuelL) >= 0.05 && g.kmPerL != null && isFinite(g.kmPerL) ? f.fuel(Number(g.kmPerL)) : '';
      var ev = g.kwhPer100Km != null && isFinite(g.kwhPer100Km) ? f.ev(Number(g.kwhPer100Km)) : '';
      return { g: 'settings', k: g.label, v: [f.km(Number(g.km)), fuel, ev].filter(Boolean).join(' · ') };
    });
  }

  /**
   * City against road, from the recorder's two buckets (RoadClassifier decides; no screen
   * classifies). Economy needs 2 km in a class to mean anything. Null without buckets: a trip or
   * period recorded before they were. f: kmPerL({km, evKm, fuelL}), fuel(kmPerL) and ev(kWh/100)
   * as text with their units.
   */
  function citySplit(city, road, f) {
    if (!city || !road) return null;
    var total = (Number(city.km) || 0) + (Number(road.km) || 0);
    var figures = function (name, b) {
      var km = Number(b.km) || 0;
      var enough = km >= 2;
      var evKm = Number(b.evKm) || 0;
      var known = evKm + (Number(b.iceKm) || 0);
      var fuelL = Number(b.fuelL) || 0;
      var kmPerL = enough ? f.kmPerL({ km: km, evKm: evKm, fuelL: fuelL }) : NaN;
      var kwh100 = enough ? ((Number(b.kwhOut) || 0) - (Number(b.kwhIn) || 0)) * 100 / km : NaN;
      return {
        name: name, km: km, fuelL: fuelL,
        pct: total >= 0.1 ? Math.round(km * 100 / total) : NaN,
        evPct: known >= 0.1 ? Math.round(evKm * 100 / known) : NaN,
        enough: enough,
        fuel: !enough ? 'poucos dados' : (isFinite(kmPerL) ? f.fuel(kmPerL) : '—'),
        ev: !enough ? 'poucos dados' : (isFinite(kwh100) ? f.ev(kwh100) : '—'),
      };
    };
    var c = figures('CIDADE', city);
    var r = figures('ESTRADA', road);
    var cut = isFinite(c.pct) ? c.pct : 0;
    var insight = '';
    if (c.enough && r.enough && c.fuelL >= 0.05 && r.fuelL >= 0.05) {
      var diff = (r.fuelL / r.km) / (c.fuelL / c.km) - 1;
      if (Math.abs(diff) >= 0.08) {
        insight = 'Combustível por km: ' + Math.round(Math.abs(diff) * 100) + '% ' + (diff < 0 ? 'menor' : 'maior') + ' na estrada que na cidade.';
      }
    }
    return {
      total: total, city: c, road: r, insight: insight,
      bar: total >= 0.1 ? 'background:linear-gradient(90deg,#9ccc3d 0 ' + cut + '%,#f2994a ' + cut + '% 100%)' : 'background:rgba(255,255,255,.12)',
    };
  }

  /** A stat row's icon and short caption, by its long label (or group:label where two groups share one). */
  var STAT_LABELS = { 'DISTÂNCIA': ['dist', 'Distância'], 'dist:TOTAL': ['dist', 'Total'], 'cost:TOTAL': ['money', 'Total'], 'TEMPO DIRIGINDO': ['time', 'Tempo'], 'VELOC. MÉDIA': ['speed', 'Média'], 'VELOC. MÁXIMA': ['speed', 'Máxima'], 'SUBIDA': ['climb', 'Subida'], 'PARADAS': ['stops', 'Paradas'], 'ACEL. / FREN. BRUSCAS': ['warn', 'Bruscas'], 'CONSUMO': ['bars', 'Consumo'], 'CONSUMO MÉDIO': ['bars', 'Média'], 'fuel:USADO': ['fuel', 'Usado'], 'ev:USADO': ['battery', 'Usado'], 'CONSUMIDO': ['fuel', 'Usado'], 'DA BATERIA': ['battery', 'Bateria'], 'ABASTECIDO': ['fuel', 'Abastecido'], '% ELÉTRICO': ['pie', 'Elétrico'], 'RECUPERADO': ['regen', 'Recuperado'], 'RECARREGADO': ['plug', 'Recarga'], 'ELÉTRICO': ['bolt', 'Elétrico'], 'COMBUSTÃO': ['fuel', 'Combustão'], 'COMBUSTÍVEL': ['fuel', 'Combustível'], 'ENERGIA': ['bolt', 'Energia'], 'POR KM': ['money', 'Por km'], 'POR TANQUE': ['fuel', 'Por tanque'], 'NO TANQUE': ['fuel', 'No tanque'], 'NO PAINEL': ['speed', 'No painel'], 'POR CARGA': ['plug', 'Por carga'], 'DESDE': ['day', 'Desde'], 'TANQUE CIDADE': ['fuel', 'Tanq. cidade'], 'TANQUE ESTRADA': ['fuel', 'Tanq. estrada'], 'CARGA CIDADE': ['plug', 'Carga cidade'], 'CARGA ESTRADA': ['plug', 'Carga estrada'] };
  var STAT_ICONS = { bars: 'M3 13h3v8H3zm5-6h3v14H8zm5 9h3v5h-3zm5-13h3v18h-3z', battery: 'M15.67 4H14V2h-4v2H8.33C7.6 4 7 4.6 7 5.33v15.34C7 21.4 7.6 22 8.33 22h7.34c.73 0 1.33-.6 1.33-1.33V5.33C17 4.6 16.4 4 15.67 4z', bolt: 'M7 2v11h3v9l7-12h-4l4-8z', climb: 'M14 6l-3.75 5 2.85 3.8-1.6 1.2C9.81 13.75 7 10 7 10l-6 8h22L14 6z', day: 'M19 4h-1V2h-2v2H8V2H6v2H5a2 2 0 0 0-2 2v14a2 2 0 0 0 2 2h14a2 2 0 0 0 2-2V6a2 2 0 0 0-2-2zm0 16H5V9h14z', dist: 'M19 15.18V7c0-2.21-1.79-4-4-4s-4 1.79-4 4v10c0 1.1-.9 2-2 2s-2-.9-2-2V8.82C8.16 8.4 9 7.3 9 6c0-1.66-1.34-3-3-3S3 4.34 3 6c0 1.3.84 2.4 2 2.82V17c0 2.21 1.79 4 4 4s4-1.79 4-4V7c0-1.1.9-2 2-2s2 .9 2 2v8.18A3 3 0 0 0 15 18c0 1.66 1.34 3 3 3s3-1.34 3-3c0-1.3-.84-2.4-2-2.82z', fuel: 'M19.77 7.23l.01-.01-3.72-3.72L15 4.56l2.11 2.11c-.94.36-1.61 1.26-1.61 2.33 0 1.38 1.12 2.5 2.5 2.5.36 0 .69-.08 1-.21v7.21c0 .55-.45 1-1 1s-1-.45-1-1V14c0-1.1-.9-2-2-2h-1V5c0-1.1-.9-2-2-2H6c-1.1 0-2 .9-2 2v16h10v-7.5h1.5v5c0 1.38 1.12 2.5 2.5 2.5s2.5-1.12 2.5-2.5V9c0-.69-.28-1.32-.73-1.77zM12 10H6V5h6v5z', money: 'M11.8 10.9c-2.27-.59-3-1.2-3-2.15 0-1.09 1.01-1.85 2.7-1.85 1.78 0 2.44.85 2.5 2.1h2.21c-.07-1.72-1.12-3.3-3.21-3.81V3h-3v2.16c-1.94.42-3.5 1.68-3.5 3.61 0 2.31 1.91 3.46 4.7 4.13 2.5.6 3 1.48 3 2.41 0 .69-.49 1.79-2.7 1.79-2.06 0-2.87-.92-2.98-2.1h-2.2c.12 2.19 1.76 3.42 3.68 3.83V21h3v-2.15c1.95-.37 3.5-1.5 3.5-3.55 0-2.84-2.43-3.81-4.7-4.4z', pie: 'M11 2v20c-5.07-.5-9-4.79-9-10s3.93-9.5 9-10zm2 0v9h9c-.47-4.74-4.26-8.53-9-9zm0 11v9c4.74-.47 8.53-4.26 9-9z', plug: 'M16 7V3h-2v4h-4V3H8v4c-1.1 0-2 .9-2 2v5.5L9.5 18v3h5v-3l3.5-3.5V9c0-1.1-.9-2-2-2z', regen: 'M17.65 6.35A8 8 0 1 0 19.73 14h-2.08A6 6 0 1 1 12 6c1.66 0 3.14.69 4.22 1.78L13 11h7V4z', speed: 'M12 4a10 10 0 0 0-8.7 15h17.4A10 10 0 0 0 12 4zm0 2.2a7.8 7.8 0 0 1 7.5 10.3h-15A7.8 7.8 0 0 1 12 6.2zm4.5 2.5-5.4 3.9a1.8 1.8 0 1 0 2.3 2.3z', stops: 'M12 2a10 10 0 1 0 0 20 10 10 0 0 0 0-20zm-1 14H9V8h2zm4 0h-2V8h2z', time: 'M12 2a10 10 0 1 0 0 20 10 10 0 0 0 0-20zm1 11H8v-2h3V6h2z', warn: 'M1 21h22L12 2 1 21zm12-3h-2v-2h2zm0-4h-2v-4h2z' };
  var STAT_GROUPS = { trip: ['VIAGEM', 'trip'], fuel: ['COMBUSTÍVEL', 'fuel'], ev: ['ELÉTRICO', 'ev'], cost: ['CUSTO', 'cost'], guide: ['ANDROID AUTO', 'guide'], settings: ['AJUSTES', 'settings'], split: ['CIDADE E ESTRADA', 'split'] };

  /** A stat row as drawn: an icon path ({@code i}) and a short caption ({@code s}) in place of the long label. */
  function statIcon(group, r) {
    var k = String(r.k);
    var hit = STAT_LABELS[group + ':' + k] || STAT_LABELS[k] || (k.indexOf('VS WLTP') === 0 ? ['pie', 'WLTP'] : null);
    var out = {};
    for (var key in r) if (Object.prototype.hasOwnProperty.call(r, key)) out[key] = r[key];
    out.i = hit ? STAT_ICONS[hit[0]] : '';
    out.s = hit ? hit[1] : k;
    return out;
  }

  /** The rows in display groups, in the order the flat list already has. */
  function statGroups(rows) {
    var out = [];
    (rows || []).forEach(function (r) {
      var g = STAT_GROUPS[r.g] ? r.g : 'trip';
      var last = out[out.length - 1];
      if (!last || last.g !== g) {
        last = { g: g, label: STAT_GROUPS[g][0], cls: STAT_GROUPS[g][1], bar: r.bar || '', rows: [] };
        out.push(last);
      }
      last.rows.push(statIcon(last.cls, r));
    });
    return out;
  }

  /** A lamp or signal is on: any value but empty and zero. */
  function lampOn(raw) {
    return raw != null && raw !== '' && Number(raw) !== 0 && raw !== '0';
  }

  /**
   * The player's battery kW: pack power from the clips (clipKw) with the trip's own kW in the
   * gaps between them (the {@code kw} the series already hold), in time order.
   */
  function playerKw(s) {
    var kw = clipKw(s);
    if (!kw) return s.kw || null;
    var gap = s.kw;
    if (!gap || !gap.t || !gap.t.length) return kw;
    var all = [];
    for (var i = 0; i < kw.t.length; i++) all.push([kw.t[i], kw.v[i]]);
    for (var k = 0; k < gap.t.length; k++) all.push([gap.t[k], gap.v[k]]);
    all.sort(function (x, y) { return x[0] - y[0]; });
    return { t: all.map(function (q) { return q[0]; }), v: all.map(function (q) { return q[1]; }) };
  }

  /** A remaining range in km as the car reports it; NaN for its sentinels. */
  function rangeKm(raw) {
    var v = raw === '' ? NaN : num(raw);
    return v >= 0 && v < 1023 ? v : NaN;
  }

  /** Round bounds for one line: its own scale, through 0 where it goes negative (Potência). */
  function chartScale(def, s) {
    var lo = Infinity, hi = -Infinity;
    for (var i = 0; i < s.v.length; i++) {
      var v = s.v[i];
      if (!isFinite(v)) continue;
      if (v < lo) lo = v;
      if (v > hi) hi = v;
    }
    if (!isFinite(lo)) return { lo: 0, hi: 1 };
    if (def.zero || (def.floor === 0 && !def.pct)) lo = Math.min(lo, 0);
    if (def.pct) {
      // A battery from 97 to 93 % is a flat line on 0–100: zoom in, but keep a few % of room.
      lo = Math.max(0, lo - 2);
      hi = Math.min(100, hi + 2);
    }
    var step = def.step || 1;
    lo = Math.floor(lo / step) * step;
    hi = Math.ceil(hi / step) * step;
    if (hi <= lo) hi = lo + step;
    // Altitude: a flat road would otherwise fill the plot with GPS noise.
    while (def.minSpan && hi - lo < def.minSpan) { hi += step; if (hi - lo < def.minSpan) lo -= step; }
    return { lo: lo, hi: hi };
  }

  /** Kilometres driven up to each sample: speed (km/h) held between samples, integrated. */
  function odometer(s) {
    var km = [];
    var sum = 0;
    for (var i = 0; i < s.t.length; i++) {
      if (i > 0) {
        var v = +s.v[i - 1];
        var dt = s.t[i] - s.t[i - 1];
        // A gap longer than a minute is not driving at the last speed seen.
        if (isFinite(v) && v > 0 && dt > 0 && dt <= 60000) sum += v * dt / 3600000;
      }
      km.push(sum);
    }
    return km;
  }

  /** The colour for a value on a line's ramp, {@code k} in 0..1 of its scale; '' when unknown. */
  function rampColor(def, v, scale) {
    // null is no value (valueAt of an empty line), not 0.
    if (v == null || !isFinite(v)) return '';
    var k = (v - scale.lo) / ((scale.hi - scale.lo) || 1);
    if (def.zero && v < 0) return def.ramp[0];
    if (def.zero) k = scale.hi > 0 ? v / scale.hi : 0;
    var r = def.ramp;
    var idx = def.zero ? 1 + Math.min(r.length - 2, Math.floor(Math.max(0, k) * (r.length - 1)))
      : Math.min(r.length - 1, Math.floor(Math.max(0, k) * r.length));
    return r[idx];
  }

  /**
   * Route pieces of one colour each, for the map: points [{t, lon, lat}] and a line's series.
   * Consecutive points of the same colour make one piece; the colour is the line's at the time of
   * the piece's start.
   */
  function routeColors(route, def, s, scale) {
    var out = [];
    var cur = null;
    for (var i = 0; i + 1 < route.length; i++) {
      var a = route[i], b = route[i + 1];
      var c = rampColor(def, valueAt(s, a.t), scale) || '#8b97a3';
      if (cur && cur.color === c) {
        cur.coords.push([b.lon, b.lat]);
      } else {
        cur = { color: c, coords: [[a.lon, a.lat], [b.lon, b.lat]] };
        out.push(cur);
      }
    }
    return out;
  }

  /**
   * Draws the chart on a 2D context. o: {W, H, dpr, total, lines: [{def, s, scale}], video:
   * [[from, to]], events: [[t, kind]], top, bottom}. Each line takes its own scale; values held
   * between samples (a step, as the car reports changes), NaN breaks the line.
   */
  function drawChart(c, o) {
    var W = o.W, H = o.H, d = o.dpr || 1;
    var top = o.top != null ? o.top : 8 * d;
    var bot = H - (o.bottom != null ? o.bottom : 10 * d);
    var total = Math.max(1, o.total);
    var x = function (t) { return t / total * W; };
    c.clearRect(0, 0, W, H);
    // Where the trip has video: a band along the bottom, as on the player's scrubber.
    c.fillStyle = 'rgba(180,140,255,.85)';
    (o.video || []).forEach(function (v) {
      c.fillRect(x(v[0]), H - 4 * d, Math.max(2 * d, x(v[1]) - x(v[0])), 4 * d);
    });
    // Stretches of road (ENERGIA's "Via"): a shade behind the lines.
    if (o.shade && o.shade.length) {
      c.fillStyle = 'rgba(242,153,74,.22)';
      o.shade.forEach(function (v) { c.fillRect(x(v[0]), top, Math.max(d, x(v[1]) - x(v[0])), bot - top); });
    }
    // Faint grid: quarters of the height, or where the caller puts it (o.grid: 0 top to 1 bottom).
    c.fillStyle = 'rgba(255,255,255,.06)';
    (o.grid || [0, 0.25, 0.5, 0.75, 1]).forEach(function (f) { c.fillRect(0, Math.round(top + (bot - top) * f), W, d); });
    (o.lines || []).forEach(function (L, n) {
      var s = L.s, sc = L.scale;
      var y = function (v) { return bot - (v - sc.lo) / ((sc.hi - sc.lo) || 1) * (bot - top); };
      if (o.smooth) {
        smoothLine(c, L, n, x, y, top, bot, d);
        return;
      }
      c.beginPath();
      var pen = false;
      var lastX = -1, lastY = 0;
      for (var i = 0; i < s.t.length; i++) {
        var v = s.v[i];
        var px = x(s.t[i]);
        if (!isFinite(v)) { pen = false; continue; }
        var py = y(v);
        if (!pen) { c.moveTo(px, py); pen = true; } else { c.lineTo(px, lastY); c.lineTo(px, py); }
        lastX = px;
        lastY = py;
      }
      if (pen && lastX < W) {
        var end = i > 0 && s.t.length ? x(Math.min(total, s.t[s.t.length - 1] + 1000)) : lastX;
        c.lineTo(end, lastY);
      }
      c.strokeStyle = L.def.color;
      c.lineWidth = (n === 0 ? 2.4 : 1.8) * d;
      c.lineJoin = 'round';
      c.globalAlpha = n === 0 ? 1 : 0.85;
      c.stroke();
      c.globalAlpha = 1;
      if (L.def.zero && sc.lo < 0) {
        c.fillStyle = 'rgba(255,255,255,.18)';
        c.fillRect(0, Math.round(y(0)), W, d);
      }
    });
    // Hard stops: a red dot along the top and a faint line down the chart, so the moment reads
    // against the lines. Turn signals: short amber ticks.
    (o.events || []).forEach(function (e) {
      var ex = x(e[0]);
      if (e[1] === 1) {
        c.fillStyle = 'rgba(226,75,74,.35)';
        c.fillRect(ex - d / 2, top, d, bot - top);
        c.fillStyle = '#E24B4A';
        c.beginPath(); c.arc(ex, 6 * d, 4.5 * d, 0, 6.3); c.fill();
      } else {
        c.fillStyle = 'rgba(239,159,39,.85)';
        c.fillRect(ex - d, 0, 2 * d, 8 * d);
      }
    });
  }

  /** "#rgb" or "#rrggbb" at an alpha; anything else as it is. */
  function withAlpha(color, a) {
    var m = /^#([0-9a-f]{3}|[0-9a-f]{6})$/i.exec(String(color));
    if (!m) return color;
    var h = m[1].length === 3 ? m[1].split('').map(function (ch) { return ch + ch; }).join('') : m[1];
    return 'rgba(' + parseInt(h.slice(0, 2), 16) + ',' + parseInt(h.slice(2, 4), 16) + ',' + parseInt(h.slice(4, 6), 16) + ',' + a + ')';
  }

  /**
   * Pure: a line's samples as smoothed runs of [x, y] in pixels, one point per {@code px} of width
   * (the mean of the samples there); a gap where a value is missing starts a new run. A value is
   * kept until the next sample, so a long wait for one stays flat instead of a slope across it.
   */
  function smoothRuns(s, x, y, px) {
    var runs = [], run = null, at = -1, sx = 0, sv = 0, k = 0;
    var flush = function () {
      if (!k) return;
      var px0 = sx / k, last = run[run.length - 1];
      if (last && px0 - last[0] > 2 * px) run.push([px0 - px, last[1]]);
      run.push([px0, y(sv / k)]);
      sx = 0; sv = 0; k = 0;
    };
    for (var i = 0; i < s.t.length; i++) {
      var v = s.v[i];
      if (!isFinite(v)) {
        if (run) { flush(); if (run.length) runs.push(run); }
        run = null; at = -1;
        continue;
      }
      var pxAt = x(s.t[i]);
      var b = Math.floor(pxAt / px);
      if (!run) run = [];
      if (b !== at && k) flush();
      at = b;
      sx += pxAt; sv += v; k++;
    }
    if (run) { flush(); if (run.length) runs.push(run); }
    return runs;
  }

  /** The PC viewer's look (o.smooth): thin curves through the samples, the first two over a fading fill. */
  function smoothLine(c, L, n, x, y, top, bot, d) {
    var trace = function (pts) {
      c.moveTo(pts[0][0], pts[0][1]);
      for (var i = 1; i < pts.length - 1; i++) {
        c.quadraticCurveTo(pts[i][0], pts[i][1], (pts[i][0] + pts[i + 1][0]) / 2, (pts[i][1] + pts[i + 1][1]) / 2);
      }
      if (pts.length > 1) c.lineTo(pts[pts.length - 1][0], pts[pts.length - 1][1]);
    };
    var runs = smoothRuns(L.s, x, y, 3 * d);
    var sc = L.scale;
    // Power fills to its zero (out above, regen below); the rest to the bottom.
    var base = L.def.zero && sc.lo < 0 && sc.hi > 0 ? y(0) : bot;
    if (n < 2) {
      var g = c.createLinearGradient(0, top, 0, bot);
      g.addColorStop(0, withAlpha(L.def.color, n === 0 ? 0.26 : 0.2));
      g.addColorStop(1, withAlpha(L.def.color, 0));
      c.fillStyle = g;
      runs.forEach(function (pts) {
        if (pts.length < 2) return;
        c.beginPath();
        trace(pts);
        c.lineTo(pts[pts.length - 1][0], base);
        c.lineTo(pts[0][0], base);
        c.closePath();
        c.fill();
      });
    }
    c.beginPath();
    runs.forEach(function (pts) { trace(pts); });
    c.strokeStyle = L.def.color;
    c.lineWidth = (n === 0 ? 1.8 : 1.5) * d;
    c.lineJoin = 'round';
    c.lineCap = 'round';
    c.globalAlpha = n === 0 ? 1 : 0.9;
    c.stroke();
    c.globalAlpha = 1;
    if (L.def.zero && sc.lo < 0) {
      c.fillStyle = 'rgba(255,255,255,.18)';
      c.fillRect(0, Math.round(y(0)), c.canvas.width, d);
    }
  }

  /** Pure: round values for an axis from lo to hi, about {@code count} steps of 1, 2, 2.5 or 5 x 10^n. */
  function niceTicks(lo, hi, count) {
    var span = hi - lo;
    if (!(span > 0)) return [lo];
    var raw = span / (count || 4);
    var p = Math.pow(10, Math.floor(Math.log(raw) / Math.LN10));
    var step = [1, 2, 2.5, 5, 10].map(function (m) { return m * p; }).filter(function (v) { return v >= raw; })[0];
    var out = [];
    for (var v = Math.ceil(lo / step) * step; v <= hi + step * 1e-9; v += step) out.push(Math.abs(v) < step * 1e-9 ? 0 : Number(v.toPrecision(12)));
    return out;
  }

  // ── ENERGIA's trip graph: the same chart, from what is kept of any trip ─────────────────────

  /** The colours of routeSegments' bands, as ENERGIA's legend paints them. */
  var BAND_COLORS = { b0: '#2fbf71', b1: '#9ccc3d', b2: '#e8b93a', b3: '#f2994a', b4: '#e5484d', none: '#8a939c' };

  /**
   * ENERGIA's lines, by its metric names (speed, ev, fuel, alt, road). rows: _energySeries'
   * [t, kmh, kw, fuelMode, fuelRate, alt]; route: the compact route, for the road stretches and
   * places. Times come back from 0. {@code road} is a shade, not a line: {def, bands}. A route
   * saved before times were kept is drawn by sample ({timed: false}).
   */
  function energyChart(rows, route, units) {
    var list = (rows || []).filter(function (r) { return !!r; });
    var out = { start: 0, total: 0, timed: false, lines: {}, km: null };
    if (list.length < 2) return out;
    var timed = list.every(function (r) { return r[0] != null && isFinite(Number(r[0])); });
    var t0 = timed ? Number(list[0][0]) : 0;
    var t = list.map(function (r, i) { return timed ? Number(r[0]) - t0 : i; });
    out.start = t0;
    out.timed = timed;
    out.total = t[t.length - 1];
    var kml = !units || units.fuel !== 'l100';
    var cons = chartLine('cons');
    var defs = {
      speed: [chartLine('spd'), function (r) { return num(r[1]); }],
      ev: [chartLine('kw'), function (r) { return num(r[2]); }],
      // Engine off reads as no consumption, not as a gap.
      fuel: [{ id: 'cons', label: cons.label, unit: kml ? 'km/L' : 'L/100 km', color: cons.color, floor: 0, step: 5 }, function (r) {
        var rate = num(r[4]);
        if (Number(r[3]) !== 1 || !(rate > 0)) return 0;
        return kml ? Math.min(40, 100 / rate) : Math.min(60, rate);
      }],
      alt: [{ id: 'alt', label: 'Altitude', unit: 'm', color: '#c9a36b', step: 10, minSpan: 20 }, function (r) { return num(r[5]); }],
    };
    Object.keys(defs).forEach(function (k) {
      var def = defs[k][0];
      var s = { t: t, v: list.map(defs[k][1]) };
      out.lines[k] = s.v.some(isFinite) ? { def: def, s: s, scale: chartScale(def, s) } : null;
    });
    var bands = [];
    var known = false;
    if (timed) (route || []).forEach(function (r, i) {
      if (!r || r[7] == null || r[8] == null) return;
      known = true;
      var next = route[i + 1];
      if (!r[8] || !next || next[7] == null) return;
      var a = Number(r[7]) - t0;
      var b = Number(next[7]) - t0;
      var last = bands[bands.length - 1];
      if (last && last[1] === a) last[1] = b;
      else if (b > a) bands.push([a, b]);
    });
    out.lines.road = known ? { def: { id: 'road', label: 'Estrada', unit: '', color: '#f2994a' }, bands: bands } : null;
    if (timed && out.lines.speed) out.km = odometer(out.lines.speed.s);
    return out;
  }

  /** Where the car was at a moment of the route ([lat, lon]), null when the route has no times. */
  function routePlace(route, ms) {
    var best = null;
    (route || []).forEach(function (r) {
      if (r && r[7] != null && r[0] != null && (!best || Number(r[7]) <= ms)) best = r;
    });
    return best ? [best[0], best[1]] : null;
  }

  return {
    BAND_COLORS: BAND_COLORS,
    energyChart: energyChart,
    routePlace: routePlace,
    CHART_LINES: CHART_LINES,
    MAX_CHART_LINES: MAX_CHART_LINES,
    chartLine: chartLine,
    chartValue: chartValue,
    chartSeries: chartSeries,
    chartScale: chartScale,
    odometer: odometer,
    consumptionNow: consumptionNow,
    rangeKm: rangeKm,
    addTlm: addTlm,
    addTripPoints: addTripPoints,
    gearLabel: gearLabel,
    flowLabel: flowLabel,
    lampOn: lampOn,
    tripStats: tripStats,
    citySplit: citySplit,
    settingRows: settingRows,
    statIcon: statIcon,
    statGroups: statGroups,
    STAT_ICONS: STAT_ICONS,
    PLAYER_LAMPS: PLAYER_LAMPS,
    PLAYER_ICONS: PLAYER_ICONS,
    clipKw: clipKw,
    playerKw: playerKw,
    rampColor: rampColor,
    routeColors: routeColors,
    drawChart: drawChart,
    CHANNELS: CHANNELS,
    cost: cost,
    DEFAULT_PRICES: DEFAULT_PRICES,
    niceTicks: niceTicks,
    smoothRuns: smoothRuns,
    kmPerL: kmPerL,
    kpis: kpis,
    model: model,
    indexAt: indexAt,
    valueAt: valueAt,
    sample: sample,
    hasVideo: hasVideo,
    routeSegments: routeSegments,
  };
}));
