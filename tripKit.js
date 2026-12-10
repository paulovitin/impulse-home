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

  return {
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
