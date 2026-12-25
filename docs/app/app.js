(function () {
  "use strict";

  const STORAGE_SESSIONS = "caminata_pwa_sessions_v1";
  const STORAGE_SETTINGS = "caminata_pwa_settings_v1";
  const STORAGE_INSTALL_DISMISSED = "caminata_pwa_install_dismissed";

  const STYLE_LIGHT = "https://tiles.openfreemap.org/styles/liberty";
  const STYLE_DARK = "https://tiles.openfreemap.org/styles/dark";
  const OSRM_FOOT_BASE = "https://routing.openstreetmap.de/routed-foot/route/v1/foot";
  const OVERPASS_URL = "https://overpass-api.de/api/interpreter";

  const WALK_MODES = {
    fat_burn: { label: "Perder peso", short: "Zona 2", speedKmh: 4.8, minKmh: 4.2, maxKmh: 5.5 },
    speed: { label: "Subir media", short: "Entreno", speedKmh: 5.6, minKmh: 5.0, maxKmh: 7.0 },
    relax: { label: "Relax", short: "Relax", speedKmh: 3.9, minKmh: 2.5, maxKmh: 4.6 }
  };

  const DEFAULT_SETTINGS = {
    theme: "auto", // auto | light | dark
    autoPause: true,
    voiceEnabled: true,
    voiceURI: "",
    mode: "fat_burn"
  };

  // ===== State =====
  const state = {
    settings: loadSettings(),
    sessions: loadSessions(),
    activeTab: "walk",

    // GPS
    watchId: null,
    lastFix: null,
    fixCount: 0,
    gpsError: "",
    followUser: true,

    // Tracking
    tracking: false,
    manualPaused: false,
    autoPaused: false,
    lowSpeedSinceMs: null,
    resumeMoveAnchor: null,
    startTimeMs: 0,
    activeElapsedMs: 0,
    lastTickMs: 0,
    trackPoints: [], // { lat, lon, alt, t, speed }
    distanceM: 0,
    elevGainM: 0,
    timerId: null,
    wakeLock: null,

    // Voice / Coach
    voices: [],
    lastCueMs: 0,

    // Explore / Planned route
    plannedRoute: null, // { name, points: [{lat,lon,alt}], distanceM, pois: [] }
    guidedRoute: null, // { name, points, distanceM, turns: [], cursorIdx, offRoute, announced: {} }
    nearbyPois: [],
    poiRadiusM: 1500,

    // AR
    arActive: false,
    arStream: null,
    headingDeg: null,
    arRafId: null,
    arListenersBound: false,

    // Maps
    walkMap: null,
    walkMapReady: false,
    userMarker: null,
    exploreMap: null,
    exploreMapReady: false,
    exploreUserMarker: null
  };

  // ===== Helpers =====
  function $(id) {
    return document.getElementById(id);
  }

  function loadSettings() {
    try {
      const raw = localStorage.getItem(STORAGE_SETTINGS);
      return Object.assign({}, DEFAULT_SETTINGS, raw ? JSON.parse(raw) : {});
    } catch (_) {
      return Object.assign({}, DEFAULT_SETTINGS);
    }
  }

  function saveSettings() {
    try {
      localStorage.setItem(STORAGE_SETTINGS, JSON.stringify(state.settings));
    } catch (_) {}
  }

  function loadSessions() {
    try {
      const raw = localStorage.getItem(STORAGE_SESSIONS);
      const parsed = raw ? JSON.parse(raw) : [];
      return Array.isArray(parsed) ? parsed : [];
    } catch (_) {
      return [];
    }
  }

  function saveSessions() {
    try {
      localStorage.setItem(STORAGE_SESSIONS, JSON.stringify(state.sessions));
    } catch (_) {
      showToast("Espacio local lleno: elimina sesiones antiguas.");
    }
  }

  let toastTimer = null;
  function showToast(msg) {
    const el = $("toast");
    el.textContent = msg;
    el.classList.remove("hidden");
    clearTimeout(toastTimer);
    toastTimer = setTimeout(() => el.classList.add("hidden"), 3000);
  }

  function isDarkActive() {
    if (state.settings.theme === "dark") return true;
    if (state.settings.theme === "light") return false;
    return window.matchMedia && window.matchMedia("(prefers-color-scheme: dark)").matches;
  }

  function mapStyleUrl() {
    return isDarkActive() ? STYLE_DARK : STYLE_LIGHT;
  }

  function toRad(deg) {
    return (deg * Math.PI) / 180;
  }

  function toDeg(rad) {
    return (rad * 180) / Math.PI;
  }

  function haversineM(lat1, lon1, lat2, lon2) {
    const R = 6371000;
    const dLat = toRad(lat2 - lat1);
    const dLon = toRad(lon2 - lon1);
    const a =
      Math.sin(dLat / 2) ** 2 +
      Math.cos(toRad(lat1)) * Math.cos(toRad(lat2)) * Math.sin(dLon / 2) ** 2;
    return 2 * R * Math.atan2(Math.sqrt(a), Math.sqrt(1 - a));
  }

  function bearingDeg(lat1, lon1, lat2, lon2) {
    const y = Math.sin(toRad(lon2 - lon1)) * Math.cos(toRad(lat2));
    const x =
      Math.cos(toRad(lat1)) * Math.sin(toRad(lat2)) -
      Math.sin(toRad(lat1)) * Math.cos(toRad(lat2)) * Math.cos(toRad(lon2 - lon1));
    return (toDeg(Math.atan2(y, x)) + 360) % 360;
  }

  function angleDiffDeg(a, b) {
    let d = ((b - a + 540) % 360) - 180;
    if (d < -180) d += 360;
    return d;
  }

  function offsetPoint(lat, lon, distM, brgDeg) {
    const R = 6371000;
    const brg = toRad(brgDeg);
    const lat1 = toRad(lat);
    const lon1 = toRad(lon);
    const d = distM / R;
    const lat2 = Math.asin(Math.sin(lat1) * Math.cos(d) + Math.cos(lat1) * Math.sin(d) * Math.cos(brg));
    const lon2 =
      lon1 +
      Math.atan2(
        Math.sin(brg) * Math.sin(d) * Math.cos(lat1),
        Math.cos(d) - Math.sin(lat1) * Math.sin(lat2)
      );
    return { lat: toDeg(lat2), lon: toDeg(lon2) };
  }

  function fmtNum(val, decimals) {
    return val.toFixed(decimals).replace(".", ",");
  }

  function fmtDuration(ms) {
    const totalSec = Math.max(0, Math.floor(ms / 1000));
    const h = Math.floor(totalSec / 3600);
    const m = Math.floor((totalSec % 3600) / 60);
    const s = totalSec % 60;
    if (h > 0) {
      return `${h}:${String(m).padStart(2, "0")}:${String(s).padStart(2, "0")}`;
    }
    return `${String(m).padStart(2, "0")}:${String(s).padStart(2, "0")}`;
  }

  function fmtShortDist(m) {
    if (m >= 1000) return `${fmtNum(m / 1000, 2)} km`;
    return `${Math.round(m)} m`;
  }

  function fmtEtaMin(distanceM, speedKmh) {
    const min = Math.max(1, Math.round((distanceM / 1000 / speedKmh) * 60));
    if (min >= 60) {
      const h = Math.floor(min / 60);
      const r = min % 60;
      return `${h} h ${r} min`;
    }
    return `${min} min`;
  }

  function escapeXml(str) {
    return String(str || "")
      .replace(/&/g, "&amp;")
      .replace(/</g, "&lt;")
      .replace(/>/g, "&gt;")
      .replace(/"/g, "&quot;");
  }

  function escapeHtml(str) {
    return escapeXml(str).replace(/'/g, "&#39;");
  }

  function formatSpokenKmh(kmh) {
    const rounded = kmh.toFixed(1).replace(".", " coma ");
    return `${rounded} kilómetros por hora`;
  }

  // ===== Theme =====
  function applyTheme(reloadMapStyle) {
    const root = document.documentElement;
    if (state.settings.theme === "dark" || state.settings.theme === "light") {
      root.setAttribute("data-theme", state.settings.theme);
    } else {
      root.removeAttribute("data-theme");
    }
    const dark = isDarkActive();
    $("themeDarkToggle").checked = dark;
    $("themeQuickBtn").textContent = dark ? "☀" : "☾";

    if (reloadMapStyle) {
      if (state.walkMap) {
        state.walkMapReady = false;
        state.walkMap.setStyle(mapStyleUrl());
      }
      if (state.exploreMap) {
        state.exploreMapReady = false;
        state.exploreMap.setStyle(mapStyleUrl());
      }
    }
  }

  // ===== Voice (es-ES) =====
  function scoreEsVoice(v) {
    const lang = (v.lang || "").toLowerCase();
    const name = (v.name || "").toLowerCase();
    let score = 0;
    if (lang === "es-es" || lang === "es_es") score += 100;
    else if (lang.startsWith("es")) score += 40;
    if (v.localService) score += 20;
    if (name.includes("monica") || name.includes("mónica") || name.includes("jorge") || name.includes("helena") || name.includes("pablo") || name.includes("lucía") || name.includes("lucia")) {
      score += 18;
    }
    if (name.includes("enhanced") || name.includes("premium") || name.includes("natural")) {
      score += 25;
    }
    return score;
  }

  function loadVoices() {
    if (!("speechSynthesis" in window)) return;
    const all = window.speechSynthesis.getVoices() || [];
    const esVoices = all
      .filter((v) => (v.lang || "").toLowerCase().startsWith("es"))
      .sort((a, b) => scoreEsVoice(b) - scoreEsVoice(a));

    state.voices = esVoices.length ? esVoices : all;
    const selects = [$("voiceSelectWalk"), $("voiceSelectHist")];

    if (!state.settings.voiceURI && esVoices.length) {
      const esEs = esVoices.find((v) => (v.lang || "").toLowerCase().replace("_", "-") === "es-es");
      state.settings.voiceURI = (esEs || esVoices[0]).voiceURI;
    }

    for (const sel of selects) {
      sel.innerHTML = "";
      if (!state.voices.length) {
        const opt = document.createElement("option");
        opt.value = "";
        opt.textContent = "Voz del sistema (es-ES)";
        sel.appendChild(opt);
        continue;
      }
      for (const v of state.voices) {
        const opt = document.createElement("option");
        opt.value = v.voiceURI;
        opt.textContent = `${v.name} (${v.lang})`;
        if (v.voiceURI === state.settings.voiceURI) opt.selected = true;
        sel.appendChild(opt);
      }
    }
  }

  function speak(text, force) {
    if (!("speechSynthesis" in window)) return;
    if (!force && !state.settings.voiceEnabled) return;
    const now = Date.now();
    if (!force && now - state.lastCueMs < 4000) return;
    state.lastCueMs = now;

    try {
      const utt = new SpeechSynthesisUtterance(text);
      utt.lang = "es-ES";
      utt.rate = 0.98;
      utt.pitch = 1.0;
      const chosen = state.voices.find((v) => v.voiceURI === state.settings.voiceURI);
      if (chosen) utt.voice = chosen;
      if (force) window.speechSynthesis.cancel();
      window.speechSynthesis.speak(utt);
    } catch (_) {}
  }

  // ===== Wake Lock =====
  async function acquireWakeLock() {
    if (!("wakeLock" in navigator) || !state.tracking) return;
    try {
      if (state.wakeLock) return;
      state.wakeLock = await navigator.wakeLock.request("screen");
      state.wakeLock.addEventListener("release", () => {
        state.wakeLock = null;
      });
    } catch (_) {}
  }

  async function releaseWakeLock() {
    if (state.wakeLock) {
      try {
        await state.wakeLock.release();
      } catch (_) {}
      state.wakeLock = null;
    }
  }

  // ===== Maps (MapLibre GL JS + OpenFreeMap) =====
  function ensureLineSourcesAndLayers(map, includeWalkTrack) {
    const emptyLine = { type: "Feature", geometry: { type: "LineString", coordinates: [] } };

    if (!map.getSource("guide-route")) {
      map.addSource("guide-route", { type: "geojson", data: emptyLine });
      map.addLayer({
        id: "guide-route-halo",
        type: "line",
        source: "guide-route",
        layout: { "line-join": "round", "line-cap": "round" },
        paint: { "line-color": "#0c4a6e", "line-width": 8, "line-opacity": 0.45 }
      });
      map.addLayer({
        id: "guide-route-line",
        type: "line",
        source: "guide-route",
        layout: { "line-join": "round", "line-cap": "round" },
        paint: { "line-color": "#38bdf8", "line-width": 4.5, "line-opacity": 0.92 }
      });
    }

    if (includeWalkTrack && !map.getSource("walk-track")) {
      map.addSource("walk-track", { type: "geojson", data: emptyLine });
      map.addLayer({
        id: "walk-track-line",
        type: "line",
        source: "walk-track",
        layout: { "line-join": "round", "line-cap": "round" },
        paint: { "line-color": "#22c55e", "line-width": 5, "line-opacity": 0.95 }
      });
    }
  }

  function createUserMarkerEl() {
    const el = document.createElement("div");
    el.style.width = "18px";
    el.style.height = "18px";
    el.style.borderRadius = "999px";
    el.style.background = "#ff6d00";
    el.style.border = "3px solid #ffffff";
    el.style.boxShadow = "0 0 0 6px rgba(255, 109, 0, 0.28), 0 2px 6px rgba(0,0,0,0.35)";
    return el;
  }

  function initWalkMap() {
    if (typeof window.maplibregl === "undefined") {
      $("walkMap").innerHTML =
        '<div style="display:flex;height:100%;align-items:center;justify-content:center;padding:24px;text-align:center;color:var(--muted);font-size:0.86rem">Mapa vectorial sin conexión en este momento. El GPS y el cronómetro siguen funcionando.</div>';
      return;
    }

    state.walkMap = new window.maplibregl.Map({
      container: "walkMap",
      style: mapStyleUrl(),
      center: [-3.7038, 40.4168],
      zoom: 14,
      attributionControl: false
    });

    state.walkMap.on("dragstart", () => {
      state.followUser = false;
    });

    state.walkMap.on("style.load", () => {
      state.walkMapReady = true;
      ensureLineSourcesAndLayers(state.walkMap, true);
      updateWalkMapData();
    });
  }

  function initExploreMap() {
    if (state.exploreMap || typeof window.maplibregl === "undefined") return;
    const center = state.lastFix ? [state.lastFix.lon, state.lastFix.lat] : [-3.7038, 40.4168];

    state.exploreMap = new window.maplibregl.Map({
      container: "exploreMap",
      style: mapStyleUrl(),
      center,
      zoom: 13.5,
      attributionControl: false
    });

    state.exploreMap.on("style.load", () => {
      state.exploreMapReady = true;
      ensureLineSourcesAndLayers(state.exploreMap, false);
      updateExploreMapData();
    });
  }

  function updateWalkMapData() {
    if (!state.walkMap || !state.walkMapReady) return;

    const trackSrc = state.walkMap.getSource("walk-track");
    if (trackSrc) {
      trackSrc.setData({
        type: "Feature",
        geometry: {
          type: "LineString",
          coordinates: state.trackPoints.map((p) => [p.lon, p.lat])
        }
      });
    }

    const guideSrc = state.walkMap.getSource("guide-route");
    if (guideSrc) {
      const pts = state.guidedRoute ? state.guidedRoute.points : [];
      guideSrc.setData({
        type: "Feature",
        geometry: {
          type: "LineString",
          coordinates: pts.map((p) => [p.lon, p.lat])
        }
      });
    }

    if (state.lastFix) {
      const lngLat = [state.lastFix.lon, state.lastFix.lat];
      if (!state.userMarker) {
        state.userMarker = new window.maplibregl.Marker({ element: createUserMarkerEl() })
          .setLngLat(lngLat)
          .addTo(state.walkMap);
        state.walkMap.easeTo({ center: lngLat, zoom: 16, duration: 500 });
      } else {
        state.userMarker.setLngLat(lngLat);
        if (state.followUser) {
          state.walkMap.easeTo({ center: lngLat, duration: 400 });
        }
      }
    }
  }

  function updateExploreMapData() {
    if (!state.exploreMap || !state.exploreMapReady) return;

    if (state.lastFix) {
      const lngLat = [state.lastFix.lon, state.lastFix.lat];
      if (!state.exploreUserMarker) {
        state.exploreUserMarker = new window.maplibregl.Marker({ element: createUserMarkerEl() })
          .setLngLat(lngLat)
          .addTo(state.exploreMap);
      } else {
        state.exploreUserMarker.setLngLat(lngLat);
      }
    }

    const guideSrc = state.exploreMap.getSource("guide-route");
    if (guideSrc) {
      const pts = state.plannedRoute ? state.plannedRoute.points : [];
      guideSrc.setData({
        type: "Feature",
        geometry: {
          type: "LineString",
          coordinates: pts.map((p) => [p.lon, p.lat])
        }
      });
      if (pts.length >= 2) {
        let minLat = Infinity, maxLat = -Infinity, minLon = Infinity, maxLon = -Infinity;
        for (const p of pts) {
          if (p.lat < minLat) minLat = p.lat;
          if (p.lat > maxLat) maxLat = p.lat;
          if (p.lon < minLon) minLon = p.lon;
          if (p.lon > maxLon) maxLon = p.lon;
        }
        state.exploreMap.fitBounds([[minLon, minLat], [maxLon, maxLat]], { padding: 34, duration: 400 });
      }
    }
  }

  // ===== Geolocation & Telemetry =====
  function startGpsWatch() {
    if (!("geolocation" in navigator)) {
      state.gpsError = "Este navegador no soporta GPS.";
      renderGpsPill();
      return;
    }
    if (state.watchId !== null) return;

    state.watchId = navigator.geolocation.watchPosition(
      onPosition,
      onPositionError,
      { enableHighAccuracy: true, maximumAge: 1500, timeout: 15000 }
    );
  }

  function onPositionError(err) {
    if (err.code === 1) state.gpsError = "Permiso de ubicación denegado";
    else if (err.code === 2) state.gpsError = "Señal GPS no disponible";
    else state.gpsError = "Buscando señal GPS…";
    renderGpsPill();
  }

  function onPosition(pos) {
    const c = pos.coords;
    const now = pos.timestamp || Date.now();
    const acc = Number.isFinite(c.accuracy) ? c.accuracy : 999;

    // Spike guard when tracking
    if (state.lastFix && state.tracking) {
      const dtSec = Math.max(0.5, (now - state.lastFix.t) / 1000);
      const jumpM = haversineM(state.lastFix.lat, state.lastFix.lon, c.latitude, c.longitude);
      if (dtSec < 10 && jumpM > 50 && jumpM / dtSec > 10 && acc > 30) {
        return;
      }
    }

    const fix = {
      lat: c.latitude,
      lon: c.longitude,
      alt: Number.isFinite(c.altitude) ? c.altitude : null,
      acc,
      speed: Number.isFinite(c.speed) && c.speed >= 0 ? c.speed : null,
      t: now
    };

    const prev = state.lastFix;
    state.lastFix = fix;
    state.fixCount += 1;
    state.gpsError = "";

    if (state.tracking && !state.manualPaused) {
      const stepDist = prev ? haversineM(prev.lat, prev.lon, fix.lat, fix.lon) : 0;
      const dtSec = prev ? Math.max(0.5, (fix.t - prev.t) / 1000) : 1;
      const effSpeedMps = fix.speed !== null ? fix.speed : stepDist / dtSec;

      // Smart Auto-Pause (~6 s below 0.35 m/s)
      if (state.settings.autoPause) {
        if (!state.autoPaused) {
          if (effSpeedMps < 0.35 && stepDist < 2.5) {
            if (state.lowSpeedSinceMs === null) state.lowSpeedSinceMs = Date.now();
            else if (Date.now() - state.lowSpeedSinceMs >= 6000) {
              state.autoPaused = true;
              state.resumeMoveAnchor = { lat: fix.lat, lon: fix.lon };
              $("autoPausePill").classList.remove("hidden");
              speak("Auto-pausa activada.", false);
            }
          } else {
            state.lowSpeedSinceMs = null;
          }
        } else {
          const movedFromAnchor = state.resumeMoveAnchor
            ? haversineM(state.resumeMoveAnchor.lat, state.resumeMoveAnchor.lon, fix.lat, fix.lon)
            : stepDist;
          if (effSpeedMps > 0.65 || movedFromAnchor >= 4.5) {
            state.autoPaused = false;
            state.lowSpeedSinceMs = null;
            state.resumeMoveAnchor = null;
            state.lastTickMs = Date.now();
            $("autoPausePill").classList.add("hidden");
            speak("Reanudando caminata.", false);
          }
        }
      } else if (state.autoPaused) {
        state.autoPaused = false;
        $("autoPausePill").classList.add("hidden");
      }

      if (!state.autoPaused) {
        const lastPt = state.trackPoints[state.trackPoints.length - 1];
        if (!lastPt) {
          state.trackPoints.push({ lat: fix.lat, lon: fix.lon, alt: fix.alt, t: fix.t, speed: effSpeedMps });
        } else {
          const d = haversineM(lastPt.lat, lastPt.lon, fix.lat, fix.lon);
          if (d >= 1.5 && d <= 200) {
            state.distanceM += d;
            if (fix.alt !== null && lastPt.alt !== null) {
              const dAlt = fix.alt - lastPt.alt;
              if (dAlt > 1.5 && dAlt < 40) state.elevGainM += dAlt;
            }
            state.trackPoints.push({ lat: fix.lat, lon: fix.lon, alt: fix.alt, t: fix.t, speed: effSpeedMps });
          }
        }
        evaluateCoach();
      }
    }

    if (state.guidedRoute) {
      updateTurnByTurnProgress(fix);
    }

    renderGpsPill();
    renderMetrics();
    updateWalkMapData();
    if (state.activeTab === "explore") updateExploreMapData();
  }

  function renderGpsPill() {
    const dot = $("gpsDot");
    const text = $("gpsText");
    const details = $("gpsDetails");

    dot.className = "status-dot";
    if (state.gpsError) {
      dot.classList.add("bad");
      text.textContent = state.gpsError;
      details.textContent = "Activa la ubicación en los ajustes del navegador o de iPhone para Caminata/Safari.";
      return;
    }
    if (!state.lastFix) {
      dot.classList.add("warn");
      text.textContent = "Esperando GPS…";
      details.textContent = "Aún no se ha recibido ninguna posición.";
      return;
    }
    const acc = Math.round(state.lastFix.acc);
    if (acc <= 20) dot.classList.add("good");
    else if (acc <= 50) dot.classList.add("warn");
    else dot.classList.add("bad");

    text.textContent = `GPS · ±${acc} m`;
    const altTxt = state.lastFix.alt !== null ? `${Math.round(state.lastFix.alt)} m` : "--";
    details.textContent = `Lat ${state.lastFix.lat.toFixed(5)} · Lon ${state.lastFix.lon.toFixed(5)} · Alt ${altTxt} · Fixes: ${state.fixCount}`;
  }

  // ===== Walk Controls & Coach =====
  function getActiveChallenge() {
    const km = parseFloat($("challengeKm").value);
    const min = parseFloat($("challengeMin").value);
    if (Number.isFinite(km) && km > 0 && Number.isFinite(min) && min > 0) {
      return {
        distanceM: km * 1000,
        targetSec: min * 60,
        targetSpeedMps: (km * 1000) / (min * 60),
        targetSpeedKmh: km / (min / 60)
      };
    }
    return null;
  }

  function evaluateCoach() {
    const elapsedSec = state.activeElapsedMs / 1000;
    const chEl = $("challengeStatus");
    const ch = getActiveChallenge();

    if (elapsedSec < 25 || state.distanceM < 40) {
      if (ch) {
        chEl.classList.remove("hidden", "behind");
        chEl.textContent = `Reto activo: ${fmtNum(ch.distanceM / 1000, 1)} km a ${fmtNum(ch.targetSpeedKmh, 1)} km/h`;
      } else {
        chEl.classList.add("hidden");
      }
      return;
    }

    const avgKmh = (state.distanceM / 1000) / (elapsedSec / 3600);

    // ChallengeCoach is authoritative when active (avoids contradictory Zone 2 cues)
    if (ch) {
      const expectedTimeAtDistSec = state.distanceM / ch.targetSpeedMps;
      const lagSec = elapsedSec - expectedTimeAtDistSec;
      const remainingM = Math.max(0, ch.distanceM - state.distanceM);
      const remainingSec = Math.max(1, ch.targetSec - elapsedSec);
      const requiredKmh = remainingM > 0 ? (remainingM / 1000) / (remainingSec / 3600) : 0;

      chEl.classList.remove("hidden");
      if (remainingM <= 0) {
        chEl.classList.remove("behind");
        chEl.textContent = `¡Reto completado! Media: ${fmtNum(avgKmh, 1)} km/h`;
        if (Date.now() - state.lastCueMs > 25000) {
          speak("Enhorabuena, has completado el reto.", false);
        }
      } else if (lagSec > 20) {
        chEl.classList.add("behind");
        const lagMin = Math.max(1, Math.round(lagSec / 60));
        chEl.textContent = `Vas ~${lagMin} min atrás · Sube a ${fmtNum(requiredKmh, 1)} km/h`;
        if (Date.now() - state.lastCueMs > 25000) {
          speak(
            `Llevas unos ${lagMin} minutos de retraso sobre el reto. Para llegar a tiempo, camina a ${formatSpokenKmh(requiredKmh)}.`,
            false
          );
        }
      } else {
        chEl.classList.remove("behind");
        chEl.textContent = `En objetivo (${fmtNum(avgKmh, 1)} km/h · obj. ${fmtNum(ch.targetSpeedKmh, 1)} km/h)`;
      }
      return;
    }

    chEl.classList.add("hidden");

    // Mode pace cues only when NO challenge is active
    if (state.settings.mode !== "relax" && Date.now() - state.lastCueMs > 30000) {
      const m = WALK_MODES[state.settings.mode] || WALK_MODES.fat_burn;
      if (avgKmh < m.minKmh) {
        speak(`Vas a ${formatSpokenKmh(avgKmh)}. Acelera ligeramente para entrar en ${m.short}.`, false);
      } else if (avgKmh > m.maxKmh) {
        speak(`Vas a ${formatSpokenKmh(avgKmh)}, un poco alto para ${m.short}. Modera el ritmo.`, false);
      }
    }
  }

  function renderMetrics() {
    $("mDistance").textContent = fmtNum(state.distanceM / 1000, 2);
    $("mTime").textContent = fmtDuration(state.activeElapsedMs);
    const hours = state.activeElapsedMs / 3600000;
    const speedKmh = hours > 0.002 ? (state.distanceM / 1000) / hours : 0;
    $("mSpeed").textContent = fmtNum(speedKmh, 1);
    $("mAlt").textContent = state.lastFix && state.lastFix.alt !== null ? Math.round(state.lastFix.alt) : "--";
  }

  function startOrToggleWalk() {
    if (!state.tracking) {
      state.tracking = true;
      state.manualPaused = false;
      state.autoPaused = false;
      state.lowSpeedSinceMs = null;
      state.startTimeMs = Date.now();
      state.activeElapsedMs = 0;
      state.lastTickMs = Date.now();
      state.trackPoints = [];
      state.distanceM = 0;
      state.elevGainM = 0;
      if (state.lastFix) {
        state.trackPoints.push({
          lat: state.lastFix.lat,
          lon: state.lastFix.lon,
          alt: state.lastFix.alt,
          t: Date.now(),
          speed: 0
        });
      }
      if (state.guidedRoute) {
        state.guidedRoute.cursorIdx = 0;
        state.guidedRoute.announced = {};
        state.guidedRoute.offRoute = false;
        $("guidedReady").classList.add("hidden");
        $("turnBanner").classList.remove("hidden");
        renderTurnBanner();
      }
      startGpsWatch();
      acquireWakeLock();
      clearInterval(state.timerId);
      state.timerId = setInterval(tickWalkTimer, 1000);
      $("startPauseBtn").textContent = "Pausar";
      $("stopSaveBtn").classList.remove("hidden");
      const m = WALK_MODES[state.settings.mode];
      speak(
        state.guidedRoute
          ? `Iniciando ruta guiada de ${fmtNum(state.guidedRoute.distanceM / 1000, 1)} kilómetros.`
          : `Caminata iniciada en modo ${m.label}.`,
        false
      );
      showToast("Caminata iniciada");
      return;
    }

    if (!state.manualPaused) {
      state.manualPaused = true;
      state.autoPaused = false;
      $("autoPausePill").classList.add("hidden");
      $("startPauseBtn").textContent = "Reanudar";
      speak("Caminata en pausa.", false);
    } else {
      state.manualPaused = false;
      state.lastTickMs = Date.now();
      $("startPauseBtn").textContent = "Pausar";
      acquireWakeLock();
      speak("Caminata reanudada.", false);
    }
  }

  function tickWalkTimer() {
    if (!state.tracking) return;
    const now = Date.now();
    if (!state.manualPaused && !state.autoPaused) {
      state.activeElapsedMs += Math.max(0, now - state.lastTickMs);
    }
    state.lastTickMs = now;
    renderMetrics();
  }

  function finishWalk() {
    if (!state.tracking) return;
    clearInterval(state.timerId);
    state.timerId = null;
    state.tracking = false;
    state.manualPaused = false;
    state.autoPaused = false;
    releaseWakeLock();

    $("autoPausePill").classList.add("hidden");
    $("startPauseBtn").textContent = "Iniciar caminata";
    $("stopSaveBtn").classList.add("hidden");
    $("challengeStatus").classList.add("hidden");

    const shouldSave = state.distanceM >= 20 || state.activeElapsedMs >= 15000;
    if (shouldSave) {
      const hours = Math.max(1 / 3600, state.activeElapsedMs / 3600000);
      const session = {
        id: String(Date.now()),
        title: state.guidedRoute ? state.guidedRoute.name : `Caminata ${WALK_MODES[state.settings.mode].short}`,
        mode: state.settings.mode,
        startedAt: state.startTimeMs,
        durationMs: state.activeElapsedMs,
        distanceM: state.distanceM,
        avgSpeedKmh: (state.distanceM / 1000) / hours,
        elevGainM: Math.round(state.elevGainM),
        points: state.trackPoints.slice(0, 1200) // keep localStorage compact
      };
      state.sessions.unshift(session);
      saveSessions();
      renderHistory();
      speak(`Caminata guardada. ${fmtNum(session.distanceM / 1000, 2)} kilómetros.`, false);
      showToast("Sesión guardada en Historial");
    } else {
      showToast("Caminata demasiado corta, no guardada.");
    }
    if (state.guidedRoute) {
      $("guidedReady").classList.remove("hidden");
      $("turnBanner").classList.add("hidden");
    }
  }

  // ===== Turn-by-Turn Navigator =====
  function extractTurns(points) {
    const turns = [];
    if (!points || points.length < 3) return turns;

    // Sample points spaced at least ~18 m apart to avoid street-curve jitter
    const sampled = [{ idx: 0, p: points[0] }];
    for (let i = 1; i < points.length - 1; i++) {
      const last = sampled[sampled.length - 1].p;
      if (haversineM(last.lat, last.lon, points[i].lat, points[i].lon) >= 18) {
        sampled.push({ idx: i, p: points[i] });
      }
    }
    sampled.push({ idx: points.length - 1, p: points[points.length - 1] });

    for (let i = 1; i < sampled.length - 1; i++) {
      const a = sampled[i - 1].p;
      const b = sampled[i].p;
      const c = sampled[i + 1].p;
      const brgIn = bearingDeg(a.lat, a.lon, b.lat, b.lon);
      const brgOut = bearingDeg(b.lat, b.lon, c.lat, c.lon);
      const delta = angleDiffDeg(brgIn, brgOut);
      const absD = Math.abs(delta);
      if (absD < 38) continue;

      let type = "straight";
      let label = "Continúa recto";
      let icon = "↑";
      if (absD >= 135) {
        type = "uturn";
        label = "Da la vuelta";
        icon = "↺";
      } else if (delta > 0) {
        type = absD >= 105 ? "sharp_right" : "right";
        label = absD >= 105 ? "Giro cerrado a la derecha" : "Gira a la derecha";
        icon = "↱";
      } else {
        type = absD >= 105 ? "sharp_left" : "left";
        label = absD >= 105 ? "Giro cerrado a la izquierda" : "Gira a la izquierda";
        icon = "↰";
      }

      // Skip consecutive turns too close to each other
      const prevTurn = turns[turns.length - 1];
      if (prevTurn && haversineM(prevTurn.lat, prevTurn.lon, b.lat, b.lon) < 35) continue;

      turns.push({ idx: sampled[i].idx, lat: b.lat, lon: b.lon, type, label, icon });
    }

    const end = points[points.length - 1];
    turns.push({ idx: points.length - 1, lat: end.lat, lon: end.lon, type: "arrive", label: "Llegada", icon: "⚑" });
    return turns;
  }

  function updateTurnByTurnProgress(fix) {
    const gr = state.guidedRoute;
    if (!gr || !gr.points.length) return;

    // Forward sliding window so circular loops don't jump straight to finish
    const pts = gr.points;
    const startIdx = Math.max(0, gr.cursorIdx - 4);
    const endIdx = Math.min(pts.length - 1, gr.cursorIdx + 35);
    let bestIdx = gr.cursorIdx;
    let bestDist = Infinity;

    for (let i = startIdx; i <= endIdx; i++) {
      const d = haversineM(fix.lat, fix.lon, pts[i].lat, pts[i].lon);
      if (d < bestDist) {
        bestDist = d;
        bestIdx = i;
      }
    }
    gr.cursorIdx = Math.max(gr.cursorIdx, bestIdx);

    // Off-route hysteresis (> 35 m confirm, <= 22 m recovery)
    if (!gr.offRoute && bestDist > 35) {
      gr.offRoute = true;
      if (state.tracking) {
        speak(`Te has salido de la ruta unos ${Math.round(bestDist)} metros.`, false);
      }
    } else if (gr.offRoute && bestDist <= 22) {
      gr.offRoute = false;
      if (state.tracking) speak("Has vuelto a la ruta.", false);
    }
    gr.offRouteDistM = Math.round(bestDist);

    // Find next turn ahead of cursorIdx
    const nextTurn = gr.turns.find((t) => t.idx >= gr.cursorIdx) || gr.turns[gr.turns.length - 1];
    gr.nextTurn = nextTurn;
    if (nextTurn) {
      const dTurn = haversineM(fix.lat, fix.lon, nextTurn.lat, nextTurn.lon);
      gr.distToTurnM = dTurn;

      if (state.tracking && !state.manualPaused && !state.autoPaused && !gr.offRoute) {
        const keyPre = `pre_${nextTurn.idx}`;
        const keyNow = `now_${nextTurn.idx}`;
        if (dTurn <= 55 && dTurn > 20 && !gr.announced[keyPre]) {
          gr.announced[keyPre] = true;
          const rounded = Math.max(20, Math.round(dTurn / 5) * 5);
          speak(`En ${rounded} metros, ${nextTurn.label.toLowerCase()}.`, false);
        } else if (dTurn <= 18 && !gr.announced[keyNow]) {
          gr.announced[keyNow] = true;
          speak(
            nextTurn.type === "arrive" ? "Has llegado a tu destino." : `Ahora, ${nextTurn.label.toLowerCase()}.`,
            false
          );
        }
      }
    }

    if (state.tracking) renderTurnBanner();
  }

  function renderTurnBanner() {
    const gr = state.guidedRoute;
    const banner = $("turnBanner");
    if (!gr || !state.tracking) {
      banner.classList.add("hidden");
      return;
    }
    banner.classList.remove("hidden");
    if (gr.offRoute) {
      banner.classList.add("off-route");
      $("turnIcon").textContent = "!";
      $("turnDist").textContent = `Fuera de ruta · ${gr.offRouteDistM || 0} m`;
      $("turnText").textContent = "Regresa a la línea azul en el mapa";
      return;
    }
    banner.classList.remove("off-route");
    const nt = gr.nextTurn || gr.turns[0];
    if (!nt) return;
    $("turnIcon").textContent = nt.icon || "↑";
    $("turnDist").textContent = Number.isFinite(gr.distToTurnM) ? fmtShortDist(gr.distToTurnM) : "-- m";
    $("turnText").textContent = nt.label;
  }

  function clearGuidedRoute() {
    state.guidedRoute = null;
    $("guidedReady").classList.add("hidden");
    $("turnBanner").classList.add("hidden");
    updateWalkMapData();
    showToast("Guía de ruta desactivada");
  }

  // ===== Explorar: Overpass POIs + OSRM Foot Routing =====
  function prioritizePois(pois) {
    return pois.slice().sort((a, b) => {
      const aNamed = a.name && a.name !== "Fuente" && a.name !== "Parque";
      const bNamed = b.name && b.name !== "Fuente" && b.name !== "Parque";
      if (aNamed !== bNamed) return aNamed ? -1 : 1;
      return a.distM - b.distM;
    });
  }

  async function fetchOverpassPois(lat, lon, radiusM) {
    const query = `
[out:json][timeout:12];
(
  node["tourism"="viewpoint"](around:${radiusM},${lat},${lon});
  node["leisure"="park"](around:${radiusM},${lat},${lon});
  way["leisure"="park"]["name"](around:${radiusM},${lat},${lon});
  node["tourism"="attraction"]["name"](around:${radiusM},${lat},${lon});
  node["natural"="spring"]["name"](around:${radiusM},${lat},${lon});
  node["amenity"="fountain"]["name"](around:${radiusM},${lat},${lon});
  relation["route"~"foot|hiking"](around:${radiusM},${lat},${lon});
);
out center 35;
`.trim();

    const resp = await fetch(OVERPASS_URL, {
      method: "POST",
      headers: { "Content-Type": "application/x-www-form-urlencoded;charset=UTF-8" },
      body: `data=${encodeURIComponent(query)}`
    });
    if (!resp.ok) throw new Error(`Overpass HTTP ${resp.status}`);
    const data = await resp.json();
    const out = [];
    const seen = new Set();

    for (const el of data.elements || []) {
      const pLat = el.lat !== undefined ? el.lat : el.center && el.center.lat;
      const pLon = el.lon !== undefined ? el.lon : el.center && el.center.lon;
      if (!Number.isFinite(pLat) || !Number.isFinite(pLon)) continue;
      const tags = el.tags || {};
      let kind = "Lugar";
      if (tags.tourism === "viewpoint") kind = "Mirador";
      else if (tags.leisure === "park") kind = "Parque";
      else if (tags.route) kind = "Sendero";
      else if (tags.tourism === "attraction") kind = "Interés";
      else if (tags.amenity === "fountain" || tags.natural === "spring") kind = "Fuente";

      const name = tags.name || kind;
      const key = `${name}_${Math.round(pLat * 1000)}_${Math.round(pLon * 1000)}`;
      if (seen.has(key)) continue;
      seen.add(key);

      out.push({
        name,
        kind,
        lat: pLat,
        lon: pLon,
        distM: haversineM(lat, lon, pLat, pLon)
      });
    }
    return prioritizePois(out).slice(0, 24);
  }

  function buildLoopWaypoints(originLat, originLon, targetDistM, pois) {
    const legRadius = Math.max(300, Math.min(3500, targetDistM / 3.8));
    const chosen = [];
    const minDist = legRadius * 0.45;
    const maxDist = legRadius * 1.45;

    for (const poi of prioritizePois(pois)) {
      if (chosen.length >= 2) break;
      if (poi.distM < minDist || poi.distM > maxDist) continue;
      const brg = bearingDeg(originLat, originLon, poi.lat, poi.lon);
      if (chosen.every((c) => Math.abs(angleDiffDeg(c.brg, brg)) >= 50)) {
        chosen.push({ lat: poi.lat, lon: poi.lon, brg, name: poi.name });
      }
    }

    const baseBrg = Math.random() * 360;
    while (chosen.length < 3) {
      let candBrg = (baseBrg + chosen.length * 120) % 360;
      if (chosen.length > 0 && chosen.some((c) => Math.abs(angleDiffDeg(c.brg, candBrg)) < 50)) {
        candBrg = (chosen[0].brg + (chosen.length === 1 ? 115 : 235)) % 360;
      }
      const p = offsetPoint(originLat, originLon, legRadius, candBrg);
      chosen.push({ lat: p.lat, lon: p.lon, brg: candBrg, name: null });
    }

    chosen.sort((a, b) => a.brg - b.brg);
    return [
      { lat: originLat, lon: originLon },
      ...chosen.map((c) => ({ lat: c.lat, lon: c.lon })),
      { lat: originLat, lon: originLon }
    ];
  }

  async function requestOsrmFootRoute(waypoints) {
    const coordStr = waypoints.map((w) => `${w.lon.toFixed(6)},${w.lat.toFixed(6)}`).join(";");
    const url = `${OSRM_FOOT_BASE}/${coordStr}?overview=full&geometries=geojson&continue_straight=true`;
    const resp = await fetch(url);
    if (!resp.ok) throw new Error(`OSRM HTTP ${resp.status}`);
    const data = await resp.json();
    const route = data.routes && data.routes[0];
    if (!route || !route.geometry || !route.geometry.coordinates) {
      throw new Error("No se encontró ruta peatonal");
    }
    const pts = route.geometry.coordinates.map(([lon, lat]) => ({ lat, lon, alt: null }));
    return { points: pts, distanceM: route.distance || 0 };
  }

  async function generateExploreRoute() {
    const btn = $("generateRouteBtn");
    const status = $("exploreStatus");
    const targetKm = parseFloat($("targetKmSlider").value) || 4;
    const targetDistM = targetKm * 1000;

    if (!state.lastFix) {
      status.textContent = "Obteniendo tu ubicación GPS para generar la ruta…";
      startGpsWatch();
      showToast("Esperando primera posición GPS");
      return;
    }

    btn.disabled = true;
    status.textContent = "Buscando calles y puntos interesantes en OpenStreetMap…";

    try {
      let pois = [];
      if ($("overpassToggle").checked) {
        try {
          pois = await fetchOverpassPois(state.lastFix.lat, state.lastFix.lon, Math.round(targetDistM * 0.55));
          state.nearbyPois = pois;
        } catch (_) {
          status.textContent = "Overpass tardó en responder; trazando bucle por calles OSM…";
        }
      }

      let wps = buildLoopWaypoints(state.lastFix.lat, state.lastFix.lon, targetDistM, pois);
      let routed = await requestOsrmFootRoute(wps);

      // One-shot distance calibration if OSRM loop deviates > 30%
      if (routed.distanceM > 300) {
        const ratio = targetDistM / routed.distanceM;
        if (ratio < 0.72 || ratio > 1.35) {
          const clamped = Math.max(0.45, Math.min(1.8, ratio));
          const adjWps = buildLoopWaypoints(state.lastFix.lat, state.lastFix.lon, targetDistM * clamped, []);
          try {
            const adj = await requestOsrmFootRoute(adjWps);
            if (Math.abs(adj.distanceM - targetDistM) < Math.abs(routed.distanceM - targetDistM)) {
              routed = adj;
            }
          } catch (_) {}
        }
      }

      const routePois = pois.slice(0, 6);
      const scenicName = routePois[0] && routePois[0].name ? `Bucle por ${routePois[0].name}` : `Ruta circular ${fmtNum(routed.distanceM / 1000, 1)} km`;
      state.plannedRoute = {
        name: scenicName,
        points: routed.points,
        distanceM: routed.distanceM,
        pois: routePois
      };
      renderPlannedRoute();
      updateExploreMapData();
      status.textContent = `Ruta lista · ${fmtNum(routed.distanceM / 1000, 2)} km por calles y senderos OSM.`;
    } catch (err) {
      status.textContent = `No se pudo generar la ruta (${err.message}). Reintenta con conexión.`;
      showToast("Error al trazar ruta OSM");
    } finally {
      btn.disabled = false;
    }
  }

  function renderPlannedRoute() {
    const r = state.plannedRoute;
    const card = $("routeResultCard");
    if (!r) {
      card.classList.add("hidden");
      return;
    }
    card.classList.remove("hidden");
    $("routeTitle").textContent = r.name;
    $("routeMeta").textContent = `${fmtNum(r.distanceM / 1000, 2)} km · ${r.points.length} puntos · Giro a giro listo`;
    $("etaSpeed").textContent = fmtEtaMin(r.distanceM, WALK_MODES.speed.speedKmh);
    $("etaFat").textContent = fmtEtaMin(r.distanceM, WALK_MODES.fat_burn.speedKmh);
    $("etaRelax").textContent = fmtEtaMin(r.distanceM, WALK_MODES.relax.speedKmh);

    const poiList = $("poiList");
    poiList.innerHTML = "";
    for (const p of r.pois || []) {
      const chip = document.createElement("span");
      chip.className = "poi-chip";
      chip.textContent = `${p.name} · ${fmtShortDist(p.distM)}`;
      poiList.appendChild(chip);
    }
  }

  function followPlannedRoute() {
    const r = state.plannedRoute;
    if (!r || r.points.length < 2) return;
    const turns = extractTurns(r.points);
    state.guidedRoute = {
      name: r.name,
      points: r.points,
      distanceM: r.distanceM,
      turns,
      cursorIdx: 0,
      offRoute: false,
      offRouteDistM: 0,
      announced: {},
      nextTurn: turns[0] || null,
      distToTurnM: state.lastFix && turns[0] ? haversineM(state.lastFix.lat, state.lastFix.lon, turns[0].lat, turns[0].lon) : null
    };

    $("guidedReadyTitle").textContent = r.name;
    $("guidedReadySub").textContent = `${fmtNum(r.distanceM / 1000, 2)} km · ${Math.max(1, turns.length - 1)} giros`;
    $("guidedReady").classList.remove("hidden");
    switchTab("walk");
    updateWalkMapData();
    showToast("Ruta cargada en Caminar");
  }

  // ===== GPX 1.1 Import / Export =====
  function buildGpxString(name, points) {
    const trkpts = points
      .map((p) => {
        const ele = Number.isFinite(p.alt) ? `<ele>${p.alt.toFixed(1)}</ele>` : "";
        const time = p.t ? `<time>${new Date(p.t).toISOString()}</time>` : "";
        return `      <trkpt lat="${p.lat.toFixed(6)}" lon="${p.lon.toFixed(6)}">${ele}${time}</trkpt>`;
      })
      .join("\n");

    return `<?xml version="1.0" encoding="UTF-8"?>
<gpx version="1.1" creator="Caminata PWA" xmlns="http://www.topografix.com/GPX/1/1">
  <metadata><name>${escapeXml(name)}</name></metadata>
  <trk>
    <name>${escapeXml(name)}</name>
    <trkseg>
${trkpts}
    </trkseg>
  </trk>
</gpx>`;
  }

  function downloadFile(filename, content, mime) {
    const blob = new Blob([content], { type: mime });
    const url = URL.createObjectURL(blob);
    const a = document.createElement("a");
    a.href = url;
    a.download = filename;
    document.body.appendChild(a);
    a.click();
    a.remove();
    setTimeout(() => URL.revokeObjectURL(url), 4000);
  }

  function handleGpxImport(file) {
    if (!file) return;
    const reader = new FileReader();
    reader.onload = () => {
      try {
        const xml = new DOMParser().parseFromString(String(reader.result || ""), "application/xml");
        let nodes = Array.from(xml.getElementsByTagName("trkpt"));
        if (!nodes.length) nodes = Array.from(xml.getElementsByTagName("rtept"));
        const pts = nodes
          .map((n) => {
            const lat = parseFloat(n.getAttribute("lat"));
            const lon = parseFloat(n.getAttribute("lon"));
            const eleEl = n.getElementsByTagName("ele")[0];
            const alt = eleEl ? parseFloat(eleEl.textContent) : null;
            return { lat, lon, alt: Number.isFinite(alt) ? alt : null };
          })
          .filter((p) => Number.isFinite(p.lat) && Number.isFinite(p.lon));

        if (pts.length < 2) {
          showToast("El archivo GPX no contiene un trazado válido.");
          return;
        }
        let distM = 0;
        for (let i = 1; i < pts.length; i++) {
          distM += haversineM(pts[i - 1].lat, pts[i - 1].lon, pts[i].lat, pts[i].lon);
        }
        const nameEl = xml.getElementsByTagName("name")[0];
        const name = (nameEl && nameEl.textContent.trim()) || file.name.replace(/\.gpx$/i, "");
        state.plannedRoute = { name, points: pts, distanceM: distM, pois: [] };
        renderPlannedRoute();
        updateExploreMapData();
        $("exploreStatus").textContent = `GPX importado: ${name} (${fmtNum(distM / 1000, 2)} km).`;
        showToast("GPX cargado correctamente");
      } catch (_) {
        showToast("No se pudo leer el archivo GPX.");
      }
    };
    reader.readAsText(file);
  }

  // ===== Vista AR =====
  async function enableAr() {
    const errEl = $("arErrorText");
    errEl.textContent = "";

    // iOS 13+ requires explicit permission request inside direct user tap
    if (
      typeof window.DeviceOrientationEvent !== "undefined" &&
      typeof window.DeviceOrientationEvent.requestPermission === "function"
    ) {
      try {
        const perm = await window.DeviceOrientationEvent.requestPermission();
        if (perm !== "granted") {
          errEl.textContent = "Permiso de brújula denegado por Safari.";
        }
      } catch (_) {
        errEl.textContent = "No se pudo solicitar el permiso de brújula.";
      }
    }

    if (!state.arListenersBound) {
      state.arListenersBound = true;
      window.addEventListener("deviceorientationabsolute", onOrientation, true);
      window.addEventListener("deviceorientation", onOrientation, true);
    }

    if (navigator.mediaDevices && navigator.mediaDevices.getUserMedia) {
      try {
        state.arStream = await navigator.mediaDevices.getUserMedia({
          video: { facingMode: { ideal: "environment" } },
          audio: false
        });
        $("arVideo").srcObject = state.arStream;
      } catch (_) {
        errEl.textContent = "Cámara no disponible: mostrando radar AR sobre fondo oscuro.";
      }
    } else {
      errEl.textContent = "Navegador sin cámara WebRTC: mostrando brújula AR.";
    }

    state.arActive = true;
    $("arPrompt").classList.add("hidden");
    startGpsWatch();
    if (!state.nearbyPois.length && state.lastFix) {
      refreshArPois();
    }
    startArLoop();
  }

  function stopArCamera() {
    if (state.arRafId) {
      cancelAnimationFrame(state.arRafId);
      state.arRafId = null;
    }
    if (state.arStream) {
      state.arStream.getTracks().forEach((t) => t.stop());
      state.arStream = null;
      $("arVideo").srcObject = null;
    }
    state.arActive = false;
  }

  function onOrientation(ev) {
    let rawHeading = null;
    if (typeof ev.webkitCompassHeading === "number" && Number.isFinite(ev.webkitCompassHeading)) {
      rawHeading = ev.webkitCompassHeading;
    } else if (typeof ev.alpha === "number" && Number.isFinite(ev.alpha)) {
      rawHeading = (360 - ev.alpha) % 360;
    }
    if (rawHeading === null) return;

    if (state.headingDeg === null) {
      state.headingDeg = rawHeading;
    } else {
      const diff = angleDiffDeg(state.headingDeg, rawHeading);
      state.headingDeg = (state.headingDeg + diff * 0.22 + 360) % 360;
    }
  }

  async function refreshArPois() {
    if (!state.lastFix) {
      showToast("Esperando ubicación GPS para AR");
      return;
    }
    try {
      state.nearbyPois = await fetchOverpassPois(state.lastFix.lat, state.lastFix.lon, state.poiRadiusM);
      showToast(`${state.nearbyPois.length} puntos AR actualizados`);
    } catch (_) {
      showToast("No se pudieron cargar puntos cercanos");
    }
  }

  function buildArTargets() {
    if (!state.lastFix) return [];
    const targets = [];

    if (state.guidedRoute && state.guidedRoute.nextTurn) {
      const t = state.guidedRoute.nextTurn;
      const d = haversineM(state.lastFix.lat, state.lastFix.lon, t.lat, t.lon);
      targets.push({
        name: t.label,
        kind: "Giro ruta",
        lat: t.lat,
        lon: t.lon,
        distM: d,
        isTurn: true
      });
    }

    for (const p of state.nearbyPois) {
      const d = haversineM(state.lastFix.lat, state.lastFix.lon, p.lat, p.lon);
      if (d <= state.poiRadiusM) {
        targets.push({ name: p.name, kind: p.kind, lat: p.lat, lon: p.lon, distM: d, isTurn: false });
      }
    }
    return targets.sort((a, b) => (a.isTurn === b.isTurn ? a.distM - b.distM : a.isTurn ? -1 : 1)).slice(0, 12);
  }

  function startArLoop() {
    const overlay = $("arOverlay");
    const offscreen = $("arOffscreenPill");
    const FOV = 60;

    function frame() {
      if (!state.arActive) return;
      const heading = state.headingDeg !== null ? state.headingDeg : 0;
      $("arCompassPill").textContent =
        state.headingDeg !== null ? `Brújula: ${Math.round(heading)}°` : "Brújula: esperando…";

      const targets = buildArTargets();
      $("arCountPill").textContent = `${targets.length} puntos`;

      const visible = [];
      let nearestOff = null;

      if (state.lastFix) {
        for (const t of targets) {
          const brg = bearingDeg(state.lastFix.lat, state.lastFix.lon, t.lat, t.lon);
          const rel = angleDiffDeg(heading, brg);
          if (Math.abs(rel) <= FOV / 2) {
            visible.push({ t, rel });
          } else if (!nearestOff || t.isTurn || t.distM < nearestOff.t.distM) {
            if (!nearestOff || !nearestOff.t.isTurn || t.isTurn) {
              nearestOff = { t, rel };
            }
          }
        }
      }

      overlay.innerHTML = "";
      visible.slice(0, 5).forEach((item, idx) => {
        const xPct = 50 + (item.rel / (FOV / 2)) * 42;
        const yPct = item.t.isTurn ? 42 : 34 + (idx % 3) * 16;
        const eta = Math.max(1, Math.round((item.t.distM / 1000 / WALK_MODES[state.settings.mode].speedKmh) * 60));
        const card = document.createElement("div");
        card.className = `ar-card${item.t.isTurn ? " turn-card" : ""}`;
        card.style.left = `${xPct}%`;
        card.style.top = `${yPct}%`;
        card.innerHTML = `<div class="ar-card-title">${escapeHtml(item.t.name)}</div><div class="ar-card-dist">${escapeHtml(fmtShortDist(item.t.distM))}</div><div class="ar-card-meta">${escapeHtml(item.t.kind)} · ~${eta} min</div>`;
        overlay.appendChild(card);
      });

      if (!visible.length && nearestOff) {
        const arrow = nearestOff.rel < 0 ? "◀ Gira izq." : "Gira der. ▶";
        offscreen.textContent = `${arrow} · ${nearestOff.t.name} (${fmtShortDist(nearestOff.t.distM)})`;
        offscreen.classList.remove("hidden");
      } else {
        offscreen.classList.add("hidden");
      }

      state.arRafId = requestAnimationFrame(frame);
    }

    cancelAnimationFrame(state.arRafId);
    state.arRafId = requestAnimationFrame(frame);
  }

  // ===== Historial & PNG Share Card (1080x1350) =====
  function renderHistory() {
    const list = $("historyList");
    $("historyCount").textContent = `${state.sessions.length} ${state.sessions.length === 1 ? "sesión" : "sesiones"}`;
    list.innerHTML = "";

    if (!state.sessions.length) {
      list.innerHTML = '<div class="card empty-state">Aún no hay caminatas guardadas. Inicia tu primera ruta desde <strong>Caminar</strong>.</div>';
      return;
    }

    for (const s of state.sessions) {
      const card = document.createElement("article");
      card.className = "card session-card";
      const dateStr = new Date(s.startedAt).toLocaleString("es-ES", {
        day: "2-digit",
        month: "short",
        hour: "2-digit",
        minute: "2-digit"
      });
      const modeLbl = WALK_MODES[s.mode] ? WALK_MODES[s.mode].short : "Caminata";

      card.innerHTML = `
        <div class="session-head">
          <div>
            <div class="session-title">${escapeHtml(s.title)}</div>
            <div class="muted">${escapeHtml(dateStr)} · ${escapeHtml(modeLbl)}</div>
          </div>
          <button class="btn btn-secondary btn-sm" data-action="delete" data-id="${escapeHtml(s.id)}" type="button">Borrar</button>
        </div>
        <div class="session-stats">
          <span class="session-stat">${fmtNum(s.distanceM / 1000, 2)} km</span>
          <span class="session-stat">${fmtDuration(s.durationMs)}</span>
          <span class="session-stat">${fmtNum(s.avgSpeedKmh || 0, 1)} km/h</span>
          <span class="session-stat">+${s.elevGainM || 0} m</span>
        </div>
        <div class="session-actions">
          <button class="btn btn-primary btn-sm" data-action="card" data-id="${escapeHtml(s.id)}" type="button">Tarjeta PNG</button>
          <button class="btn btn-secondary btn-sm" data-action="gpx" data-id="${escapeHtml(s.id)}" type="button">Exportar .gpx</button>
        </div>
      `;
      list.appendChild(card);
    }
  }

  async function shareSessionCardPng(session) {
    const canvas = document.createElement("canvas");
    canvas.width = 1080;
    canvas.height = 1350;
    const ctx = canvas.getContext("2d");

    // Forest gradient background
    const grad = ctx.createLinearGradient(0, 0, 0, 1350);
    grad.addColorStop(0, "#102114");
    grad.addColorStop(1, "#0b140d");
    ctx.fillStyle = grad;
    ctx.fillRect(0, 0, 1080, 1350);

    // Header
    ctx.fillStyle = "#81c784";
    ctx.font = "bold 40px -apple-system, BlinkMacSystemFont, sans-serif";
    ctx.fillText("CAMINATA", 80, 110);

    ctx.fillStyle = "#e9f0e9";
    ctx.font = "bold 56px -apple-system, BlinkMacSystemFont, sans-serif";
    ctx.fillText(session.title.slice(0, 26), 80, 190);

    ctx.fillStyle = "#a6b7a7";
    ctx.font = "30px -apple-system, BlinkMacSystemFont, sans-serif";
    const dateStr = new Date(session.startedAt).toLocaleDateString("es-ES", {
      weekday: "long",
      day: "numeric",
      month: "long",
      year: "numeric"
    });
    ctx.fillText(dateStr, 80, 240);

    // Route box
    ctx.fillStyle = "rgba(255,255,255,0.05)";
    ctx.strokeStyle = "rgba(129,199,132,0.28)";
    ctx.lineWidth = 3;
    ctx.beginPath();
    ctx.roundRect(80, 290, 920, 620, 36);
    ctx.fill();
    ctx.stroke();

    const pts = session.points || [];
    if (pts.length >= 2) {
      let minLat = Infinity, maxLat = -Infinity, minLon = Infinity, maxLon = -Infinity;
      for (const p of pts) {
        if (p.lat < minLat) minLat = p.lat;
        if (p.lat > maxLat) maxLat = p.lat;
        if (p.lon < minLon) minLon = p.lon;
        if (p.lon > maxLon) maxLon = p.lon;
      }
      const spanLat = Math.max(0.0005, maxLat - minLat);
      const spanLon = Math.max(0.0005, maxLon - minLon);
      const pad = 70;
      const boxW = 920 - pad * 2;
      const boxH = 620 - pad * 2;
      const scale = Math.min(boxW / spanLon, boxH / spanLat);
      const ox = 80 + pad + (boxW - spanLon * scale) / 2;
      const oy = 290 + pad + (boxH - spanLat * scale) / 2;

      ctx.strokeStyle = "#4ade80";
      ctx.lineWidth = 10;
      ctx.lineJoin = "round";
      ctx.lineCap = "round";
      ctx.beginPath();
      pts.forEach((p, idx) => {
        const x = ox + (p.lon - minLon) * scale;
        const y = oy + (maxLat - p.lat) * scale;
        if (idx === 0) ctx.moveTo(x, y);
        else ctx.lineTo(x, y);
      });
      ctx.stroke();

      // Start & end markers
      const sx = ox + (pts[0].lon - minLon) * scale;
      const sy = oy + (maxLat - pts[0].lat) * scale;
      const ex = ox + (pts[pts.length - 1].lon - minLon) * scale;
      const ey = oy + (maxLat - pts[pts.length - 1].lat) * scale;
      ctx.fillStyle = "#38bdf8";
      ctx.beginPath();
      ctx.arc(sx, sy, 14, 0, Math.PI * 2);
      ctx.fill();
      ctx.fillStyle = "#ff9800";
      ctx.beginPath();
      ctx.arc(ex, ey, 14, 0, Math.PI * 2);
      ctx.fill();
    } else {
      ctx.fillStyle = "#a6b7a7";
      ctx.font = "34px -apple-system, BlinkMacSystemFont, sans-serif";
      ctx.textAlign = "center";
      ctx.fillText("Trazado local registrado", 540, 610);
      ctx.textAlign = "left";
    }

    // Metrics
    const metrics = [
      { lbl: "DISTANCIA", val: `${fmtNum(session.distanceM / 1000, 2)} km` },
      { lbl: "TIEMPO", val: fmtDuration(session.durationMs) },
      { lbl: "VELOCIDAD", val: `${fmtNum(session.avgSpeedKmh || 0, 1)} km/h` },
      { lbl: "DESNIVEL +", val: `+${session.elevGainM || 0} m` }
    ];
    metrics.forEach((m, i) => {
      const col = i % 2;
      const row = Math.floor(i / 2);
      const x = 80 + col * 480;
      const y = 995 + row * 145;
      ctx.fillStyle = "#a6b7a7";
      ctx.font = "bold 26px -apple-system, BlinkMacSystemFont, sans-serif";
      ctx.fillText(m.lbl, x, y);
      ctx.fillStyle = "#f4f7f2";
      ctx.font = "bold 62px -apple-system, BlinkMacSystemFont, sans-serif";
      ctx.fillText(m.val, x, y + 66);
    });

    ctx.fillStyle = "#6c856e";
    ctx.font = "24px -apple-system, BlinkMacSystemFont, sans-serif";
    ctx.fillText("karnak1973.github.io/caminata · Local-first", 80, 1295);

    canvas.toBlob(async (blob) => {
      if (!blob) return;
      const fileName = `caminata-${session.id}.png`;
      const file = new File([blob], fileName, { type: "image/png" });
      if (navigator.canShare && navigator.canShare({ files: [file] })) {
        try {
          await navigator.share({ files: [file], title: session.title });
          return;
        } catch (_) {}
      }
      const url = URL.createObjectURL(blob);
      const a = document.createElement("a");
      a.href = url;
      a.download = fileName;
      document.body.appendChild(a);
      a.click();
      a.remove();
      setTimeout(() => URL.revokeObjectURL(url), 4000);
      showToast("Tarjeta PNG descargada");
    }, "image/png");
  }

  // ===== Safety Check-in / SOS =====
  function buildSafetyMessage() {
    const urgent = $("sosUrgentToggle").checked;
    const prefix = urgent ? "EMERGENCIA SOS — Necesito ayuda." : "Check-in Caminata: estoy bien.";
    if (!state.lastFix) {
      return `${prefix} (Sin señal GPS actual en el dispositivo.)`;
    }
    const lat = state.lastFix.lat.toFixed(6);
    const lon = state.lastFix.lon.toFixed(6);
    const alt = state.lastFix.alt !== null ? `${Math.round(state.lastFix.alt)} m` : "n/d";
    const acc = Math.round(state.lastFix.acc);
    const mapUrl = `https://www.openstreetmap.org/?mlat=${lat}&mlon=${lon}#map=17/${lat}/${lon}`;
    return `${prefix}\nUbicación: ${lat}, ${lon} (±${acc} m, alt. ${alt})\nMapa: ${mapUrl}`;
  }

  function refreshSosModal() {
    const msg = buildSafetyMessage();
    $("sosPreview").textContent = msg;
    const encoded = encodeURIComponent(msg);
    $("sosWhatsappBtn").href = `https://wa.me/?text=${encoded}`;
    const isIos = /iPhone|iPad|iPod/i.test(navigator.userAgent);
    $("sosSmsBtn").href = isIos ? `sms:&body=${encoded}` : `sms:?body=${encoded}`;
  }

  // ===== Navigation =====
  function switchTab(tab) {
    if (state.activeTab === "ar" && tab !== "ar") {
      stopArCamera();
    }
    state.activeTab = tab;

    document.querySelectorAll(".tab-panel").forEach((el) => el.classList.remove("active"));
    document.querySelectorAll(".nav-item").forEach((el) => el.classList.toggle("active", el.dataset.tab === tab));
    $(`tab-${tab}`).classList.add("active");

    if (tab === "walk" && state.walkMap) {
      setTimeout(() => state.walkMap.resize(), 60);
    } else if (tab === "explore") {
      initExploreMap();
      setTimeout(() => {
        if (state.exploreMap) {
          state.exploreMap.resize();
          updateExploreMapData();
        }
      }, 60);
    } else if (tab === "history") {
      renderHistory();
    }
  }

  // ===== iOS Install Tip =====
  function maybeShowIosInstallBanner() {
    const isIos = /iPhone|iPad|iPod/i.test(navigator.userAgent);
    const isStandalone = window.navigator.standalone === true || window.matchMedia("(display-mode: standalone)").matches;
    const dismissed = localStorage.getItem(STORAGE_INSTALL_DISMISSED) === "1";
    if (isIos && !isStandalone && !dismissed) {
      $("installBanner").classList.remove("hidden");
    }
  }

  // ===== Wire Events =====
  function bindEvents() {
    document.querySelectorAll(".nav-item").forEach((btn) => {
      btn.addEventListener("click", () => switchTab(btn.dataset.tab));
    });

    $("dismissInstallBtn").addEventListener("click", () => {
      $("installBanner").classList.add("hidden");
      localStorage.setItem(STORAGE_INSTALL_DISMISSED, "1");
    });

    // GPS details pill
    $("gpsPill").addEventListener("click", () => {
      const box = $("gpsDetails");
      const open = box.classList.toggle("hidden") === false;
      $("gpsPill").setAttribute("aria-expanded", String(open));
    });

    // Theme toggles
    function toggleTheme() {
      state.settings.theme = isDarkActive() ? "light" : "dark";
      saveSettings();
      applyTheme(true);
    }
    $("themeQuickBtn").addEventListener("click", toggleTheme);
    $("themeDarkToggle").addEventListener("change", (e) => {
      state.settings.theme = e.target.checked ? "dark" : "light";
      saveSettings();
      applyTheme(true);
    });

    // Recenter
    $("recenterBtn").addEventListener("click", () => {
      state.followUser = true;
      if (state.walkMap && state.lastFix) {
        state.walkMap.easeTo({ center: [state.lastFix.lon, state.lastFix.lat], zoom: 16, duration: 400 });
      } else {
        startGpsWatch();
        showToast("Centrando al recibir GPS…");
      }
    });

    // Mode chips
    document.querySelectorAll("[data-mode]").forEach((chip) => {
      chip.classList.toggle("active", chip.dataset.mode === state.settings.mode);
      chip.addEventListener("click", () => {
        state.settings.mode = chip.dataset.mode;
        saveSettings();
        document.querySelectorAll("[data-mode]").forEach((c) => c.classList.toggle("active", c === chip));
      });
    });

    // Walk controls
    $("startPauseBtn").addEventListener("click", startOrToggleWalk);
    $("stopSaveBtn").addEventListener("click", finishWalk);
    $("toggleWalkOptionsBtn").addEventListener("click", () => {
      const open = $("walkOptions").classList.toggle("hidden") === false;
      $("toggleWalkOptionsBtn").setAttribute("aria-expanded", String(open));
      $("toggleWalkOptionsBtn").textContent = open
        ? "▴ Ocultar opciones"
        : "▾ Reto, voz es-ES y auto-pausa";
    });
    $("clearReadyGuideBtn").addEventListener("click", clearGuidedRoute);
    $("stopGuideBtn").addEventListener("click", clearGuidedRoute);

    // Sync auto-pause checkboxes
    const syncAutoPause = (val) => {
      state.settings.autoPause = val;
      saveSettings();
      $("autoPauseToggle").checked = val;
      $("autoPauseToggleHist").checked = val;
    };
    $("autoPauseToggle").checked = state.settings.autoPause;
    $("autoPauseToggleHist").checked = state.settings.autoPause;
    $("autoPauseToggle").addEventListener("change", (e) => syncAutoPause(e.target.checked));
    $("autoPauseToggleHist").addEventListener("change", (e) => syncAutoPause(e.target.checked));

    // Voice controls
    $("voiceToggle").checked = state.settings.voiceEnabled;
    $("voiceToggle").addEventListener("change", (e) => {
      state.settings.voiceEnabled = e.target.checked;
      saveSettings();
    });

    const syncVoiceSelect = (uri) => {
      state.settings.voiceURI = uri;
      saveSettings();
      $("voiceSelectWalk").value = uri;
      $("voiceSelectHist").value = uri;
    };
    $("voiceSelectWalk").addEventListener("change", (e) => syncVoiceSelect(e.target.value));
    $("voiceSelectHist").addEventListener("change", (e) => syncVoiceSelect(e.target.value));
    $("testVoiceWalkBtn").addEventListener("click", () =>
      speak("Prueba de voz en español de España. Vas a 4 coma 8 kilómetros por hora.", true)
    );
    $("testVoiceHistBtn").addEventListener("click", () =>
      speak("En cuarenta metros, gira a la derecha.", true)
    );

    // Explore
    $("targetKmSlider").addEventListener("input", (e) => {
      $("targetKmLabel").textContent = `${fmtNum(parseFloat(e.target.value), 1)} km`;
    });
    $("generateRouteBtn").addEventListener("click", generateExploreRoute);
    $("followRouteBtn").addEventListener("click", followPlannedRoute);
    $("exportPlannedGpxBtn").addEventListener("click", () => {
      if (!state.plannedRoute) return;
      downloadFile(
        `caminata-ruta-${Date.now()}.gpx`,
        buildGpxString(state.plannedRoute.name, state.plannedRoute.points),
        "application/gpx+xml"
      );
    });
    $("importGpxBtn").addEventListener("click", () => $("gpxFileInput").click());
    $("gpxFileInput").addEventListener("change", (e) => {
      handleGpxImport(e.target.files && e.target.files[0]);
      e.target.value = "";
    });

    // AR
    $("enableArBtn").addEventListener("click", enableAr);
    $("arRefreshPoisBtn").addEventListener("click", refreshArPois);
    document.querySelectorAll(".ar-radius-btn").forEach((btn) => {
      btn.addEventListener("click", () => {
        state.poiRadiusM = parseInt(btn.dataset.radius, 10) || 1500;
        document.querySelectorAll(".ar-radius-btn").forEach((b) => b.classList.toggle("active", b === btn));
        if (state.lastFix) refreshArPois();
      });
    });

    // History delegation
    $("historyList").addEventListener("click", (e) => {
      const btn = e.target.closest("button[data-action]");
      if (!btn) return;
      const id = btn.dataset.id;
      const session = state.sessions.find((s) => s.id === id);
      if (!session) return;

      if (btn.dataset.action === "delete") {
        state.sessions = state.sessions.filter((s) => s.id !== id);
        saveSessions();
        renderHistory();
        showToast("Sesión eliminada");
      } else if (btn.dataset.action === "gpx") {
        downloadFile(
          `caminata-${session.id}.gpx`,
          buildGpxString(session.title, session.points || []),
          "application/gpx+xml"
        );
      } else if (btn.dataset.action === "card") {
        shareSessionCardPng(session);
      }
    });

    // Safety modal
    $("sosBtn").addEventListener("click", () => {
      refreshSosModal();
      $("sosModal").classList.remove("hidden");
    });
    $("closeSosBtn").addEventListener("click", () => $("sosModal").classList.add("hidden"));
    $("sosModal").addEventListener("click", (e) => {
      if (e.target === $("sosModal")) $("sosModal").classList.add("hidden");
    });
    $("sosUrgentToggle").addEventListener("change", refreshSosModal);
    $("sosShareBtn").addEventListener("click", async () => {
      const msg = buildSafetyMessage();
      if (navigator.share) {
        try {
          await navigator.share({ title: "Caminata · Ubicación", text: msg });
        } catch (_) {}
      } else {
        try {
          await navigator.clipboard.writeText(msg);
          showToast("Ubicación copiada");
        } catch (_) {}
      }
    });
    $("sosCopyBtn").addEventListener("click", async () => {
      try {
        await navigator.clipboard.writeText(buildSafetyMessage());
        showToast("Coordenadas copiadas");
      } catch (_) {
        showToast("No se pudo copiar");
      }
    });

    // Re-acquire wake lock when returning to foreground
    document.addEventListener("visibilitychange", () => {
      if (document.visibilityState === "visible" && state.tracking && !state.manualPaused) {
        acquireWakeLock();
      }
    });
  }

  // ===== Register Service Worker =====
  function registerServiceWorker() {
    if ("serviceWorker" in navigator) {
      window.addEventListener("load", () => {
        navigator.serviceWorker.register("./sw.js").catch(() => {});
      });
    }
  }

  // ===== Boot =====
  applyTheme(false);
  bindEvents();
  initWalkMap();
  loadVoices();
  if ("speechSynthesis" in window) {
    window.speechSynthesis.onvoiceschanged = loadVoices;
  }
  renderHistory();
  startGpsWatch();
  maybeShowIosInstallBanner();
  registerServiceWorker();
})();
