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
    if (!isFinite(v)) return '';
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
    // Faint grid: quarters of the height.
    c.fillStyle = 'rgba(255,255,255,.06)';
    for (var g = 0; g <= 4; g++) c.fillRect(0, Math.round(top + (bot - top) * g / 4), W, d);
    (o.lines || []).forEach(function (L, n) {
      var s = L.s, sc = L.scale;
      var y = function (v) { return bot - (v - sc.lo) / ((sc.hi - sc.lo) || 1) * (bot - top); };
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
    rampColor: rampColor,
    routeColors: routeColors,
    drawChart: drawChart,
    CHANNELS: CHANNELS,
    cost: cost,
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
