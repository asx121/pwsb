(() => {
  const DEFAULT_APP_ID = "a6c35f85-fddc-41b9-a09e-e2d1ba445398";

  const state = {
    locations: { states: {}, coords: {} },
    imdAlerts: [],
    quakes: [],
    activeAlerts: [],
    alertHistory: [],
    historyStatusFilter: "all",
    historyCategoryFilter: "all",
    historySearchQuery: "",
    clockTimer: null,
    authConfigured: false,
    dashboardBooted: false,
    refreshTimer: null,
    map: null,
    targetMarker: null,
    targetCircle: null,
    originMarker: null,
    imdLayer: null,
    quakeLayer: null,
    originLat: 26.8467,
    originLon: 80.9462
  };

  const $ = (id) => document.getElementById(id);

  function setText(id, val) {
    const el = $(id);
    if (el) el.textContent = val;
  }

  function escapeHtml(str) {
    return String(str || "")
      .replace(/&/g, "&amp;")
      .replace(/</g, "&lt;")
      .replace(/>/g, "&gt;")
      .replace(/"/g, "&quot;");
  }

  function sevTagClass(sev) {
    const s = String(sev || "").toLowerCase();
    if (s === "extreme") return "tag-extreme";
    if (s === "severe") return "tag-severe";
    if (s === "moderate") return "tag-moderate";
    return "tag-advisory";
  }

  function getSelectedScope() {
    const checked = document.querySelector('input[name="targetScope"]:checked');
    return checked ? checked.value : "state";
  }

  function setSelectedScope(val) {
    const radio = document.querySelector(`input[name="targetScope"][value="${val}"]`);
    if (radio) radio.checked = true;
    applyScopeUi();
  }

  function findStateEntry(query) {
    const q = String(query || "").trim().toLowerCase();
    if (!q) return null;
    for (const [stName, info] of Object.entries(state.locations.states || {})) {
      if (stName.toLowerCase() === q) return { name: stName, ...info };
    }
    for (const [stName, info] of Object.entries(state.locations.states || {})) {
      if (stName.toLowerCase().includes(q)) return { name: stName, ...info };
    }
    return null;
  }

  function findCityEntry(query) {
    const q = String(query || "").trim().toLowerCase();
    if (!q) return null;
    for (const [stName, info] of Object.entries(state.locations.states || {})) {
      for (const city of (info.cities || [])) {
        if (city.toLowerCase() === q) {
          const cCoord = state.locations.coords[city.toLowerCase()] || [info.lat, info.lon];
          return { city, state: stName, lat: cCoord[0], lon: cCoord[1] };
        }
      }
    }
    const direct = state.locations.coords[q];
    if (direct) {
      return { city: query.trim(), state: "", lat: direct[0], lon: direct[1] };
    }
    return null;
  }

  function nearestIndianPlace(lat, lon) {
    let best = { label: "India", state: "", city: "", isState: false, dist: 99999 };
    for (const [stName, info] of Object.entries(state.locations.states || {})) {
      for (const city of (info.cities || [])) {
        const cCoord = state.locations.coords[city.toLowerCase()];
        if (!cCoord) continue;
        const d = Math.hypot(lat - cCoord[0], lon - cCoord[1]);
        if (d < best.dist) {
          best = { label: `${city}, ${stName}`, state: stName, city, isState: false, dist: d };
        }
      }
    }
    return best;
  }

  async function loadLocationsDirectory() {
    try {
      const res = await fetch("/api/locations");
      if (!res.ok) return;
      state.locations = await res.json();

      const stList = $("statesDatalist");
      const ctList = $("citiesDatalist");
      const allList = $("allLocationsDatalist");
      if (stList) stList.innerHTML = "";
      if (ctList) ctList.innerHTML = "";
      if (allList) allList.innerHTML = "";

      Object.entries(state.locations.states || {}).forEach(([stName, info]) => {
        stList?.insertAdjacentHTML("beforeend", `<option value="${escapeHtml(stName)}"></option>`);
        allList?.insertAdjacentHTML("beforeend", `<option value="${escapeHtml(stName)}"></option>`);
        (info.cities || []).forEach((city) => {
          ctList?.insertAdjacentHTML("beforeend", `<option value="${escapeHtml(city)}"></option>`);
          allList?.insertAdjacentHTML("beforeend", `<option value="${escapeHtml(city)}, ${escapeHtml(stName)}"></option>`);
        });
      });
      ["Kathmandu, Nepal", "Hindu Kush, Afghanistan", "Sagaing, Myanmar", "Tibet, China"].forEach((ext) => {
        allList?.insertAdjacentHTML("beforeend", `<option value="${escapeHtml(ext)}"></option>`);
      });

      applyScopeUi();
    } catch (_) {}
  }

  function calculateMagnitudeFromRadius(radiusKm) {
    const r = Math.max(5, Number(radiusKm) || 5);
    const mag = 2.0 + 1.75 * Math.log10(r);
    return Math.min(8.5, Math.max(3.0, mag)).toFixed(1);
  }

  function buildEarthquakeDefaultCopy(magVal) {
    const m = Number(magVal);
    const safeMag = Number.isFinite(m) && m > 0 ? m : 4.5;
    const mStr = safeMag.toFixed(1);
    if (safeMag < 4.0) {
      return {
        title: "Earthquake Warning",
        severity: "Low",
        message: `Mild tremors detected in your area with a magnitude of M ${mStr}. No damage is expected. Stay calm and continue your normal activities.`
      };
    }
    if (safeMag < 5.0) {
      return {
        title: "Earthquake Warning",
        severity: "Moderate",
        message: `Moderate shaking of magnitude M ${mStr} reported nearby. Stay away from windows, glass, and heavy objects that could fall. Be prepared for aftershocks.`
      };
    }
    return {
      title: "Earthquake Warning",
      severity: "Extreme",
      message: `Strong earthquake of magnitude M ${mStr} detected! DROP, COVER, and HOLD ON immediately. Move to an open area away from buildings, trees, and power lines once shaking stops.`
    };
  }

  function applyEarthquakeDefaultTextIfNeeded(force = false) {
    if ($("disasterType")?.value !== "Earthquake") return;
    const magRaw = parseFloat($("quakeMagnitude")?.value || "");
    const copy = buildEarthquakeDefaultCopy(magRaw || 4.5);
    const curTitle = ($("alertTitle")?.value || "").trim();
    const curMsg = ($("alertMessage")?.value || "").trim();
    const isAutoMsg = !curMsg ||
      curMsg.startsWith("Mild tremors detected in your area") ||
      curMsg.startsWith("Moderate shaking of magnitude") ||
      curMsg.startsWith("Strong earthquake of magnitude") ||
      curMsg.startsWith("Earthquake of magnitude");
    if (force || !curTitle || curTitle === "Earthquake Warning" || curTitle.startsWith("EARTHQUAKE M")) {
      if ($("alertTitle")) $("alertTitle").value = copy.title;
    }
    if (force || isAutoMsg) {
      if ($("alertMessage")) $("alertMessage").value = copy.message;
    }
    if ($("alertSeverity")) $("alertSeverity").value = copy.severity;
    if ($("fullScreenAlert")) $("fullScreenAlert").checked = true;
  }

  function syncRadiusAndMagnitude(radiusKm, options = {}) {
    const { updateSlider = true, updateNumber = true, updateMag = true, flyMap = false } = options;
    const clamped = Math.max(0, Math.min(3000, Math.round(Number(radiusKm) || 0)));
    if (updateSlider && $("alertRadiusSlider")) {
      $("alertRadiusSlider").value = Math.min(1000, Math.max(5, clamped || 5));
    }
    if (updateNumber && $("alertRadius")) {
      $("alertRadius").value = clamped;
    }

    const effectiveR = clamped > 0 ? clamped : 45;
    const calcMag = calculateMagnitudeFromRadius(effectiveR);
    if (updateMag && $("quakeMagnitude")) {
      $("quakeMagnitude").value = calcMag;
      if ($("quakeDepth") && !$("quakeDepth").value.trim()) {
        $("quakeDepth").value = "10 km";
      }
    }

    setText("radiusMagLiveBadge", `Radius: ${clamped} km • Auto Magnitude: M ${calcMag}`);
    setText("autoMagSummaryBox", `${clamped} km Radius → Estimated Earthquake Magnitude: M ${calcMag}`);
    applyEarthquakeDefaultTextIfNeeded(false);
    updateTargetMarker(flyMap);
  }

  function applyScopeUi() {
    const scope = getSelectedScope();
    const stateBox = $("stateTargetBox");
    const cityBox = $("cityTargetBox");
    const chipsBox = $("coveredCitiesChips");
    const badge = $("targetScopeBadge");

    stateBox?.classList.toggle("hidden", scope !== "state");
    cityBox?.classList.toggle("hidden", scope !== "city");

    if (scope === "state") {
      if (badge) badge.textContent = "Statewide (All Cities)";
      const stRaw = ($("targetStateInput")?.value || "Uttar Pradesh").trim();
      const stObj = findStateEntry(stRaw);
      if (stObj) {
        const cities = stObj.cities || [];
        setText("coveredCitiesSummary", `All ${cities.length} districts & major cities of ${stObj.name} covered.`);
        if ($("alertLocation")) $("alertLocation").value = `${stObj.name} (All ${cities.length} Districts & Cities)`;
        if ($("alertLat")) $("alertLat").value = stObj.lat.toFixed(4);
        if ($("alertLon")) $("alertLon").value = stObj.lon.toFixed(4);
        syncRadiusAndMagnitude(stObj.radius_km || 250, { flyMap: true });
        if (chipsBox) {
          chipsBox.innerHTML = cities.map((c) => `<span class="city-chip">${escapeHtml(c)}</span>`).join("");
        }
      } else {
        setText("coveredCitiesSummary", `Statewide alert for ${stRaw}`);
        if ($("alertLocation")) $("alertLocation").value = `${stRaw} (Statewide)`;
        if (chipsBox) chipsBox.innerHTML = "";
      }
    } else if (scope === "city") {
      if (badge) badge.textContent = "City-Wise Target";
      const ctRaw = ($("targetCityInput")?.value || "Lucknow").trim();
      const ctObj = findCityEntry(ctRaw);
      if (ctObj) {
        if ($("cityParentState")) $("cityParentState").value = ctObj.state || "India";
        const locLabel = ctObj.state ? `${ctObj.city}, ${ctObj.state}` : ctObj.city;
        if ($("alertLocation")) $("alertLocation").value = locLabel;
        if ($("alertLat")) $("alertLat").value = ctObj.lat.toFixed(4);
        if ($("alertLon")) $("alertLon").value = ctObj.lon.toFixed(4);
        const curR = parseFloat($("alertRadiusSlider")?.value || "45") || 45;
        syncRadiusAndMagnitude(curR, { flyMap: true });
        if (chipsBox) chipsBox.innerHTML = `<span class="city-chip">Target City: ${escapeHtml(locLabel)}</span>`;
      } else {
        if ($("alertLocation")) $("alertLocation").value = ctRaw;
        if (chipsBox) chipsBox.innerHTML = "";
      }
    } else if (scope === "all") {
      if (badge) badge.textContent = "All India Broadcast";
      if ($("alertLocation")) $("alertLocation").value = "All India (All States & Cities)";
      if ($("alertLat")) $("alertLat").value = "22.5937";
      if ($("alertLon")) $("alertLon").value = "78.9629";
      syncRadiusAndMagnitude(0, { updateSlider: false, updateMag: false, flyMap: true });
      if (chipsBox) chipsBox.innerHTML = `<span class="city-chip">All 36 States &amp; UTs of India</span>`;
    } else {
      if (badge) badge.textContent = "Custom Map Geo-Radius";
      if (chipsBox) chipsBox.innerHTML = `<span class="city-chip">Custom Map Coordinates &amp; Radius</span>`;
    }

    syncOriginDefaultsIfNeeded();
    updateTargetMarker();
  }

  function syncOriginDefaultsIfNeeded() {
    const country = $("originCountry")?.value || "India (Same State/City)";
    if (country === "India (Same State/City)") {
      const targetLoc = ($("alertLocation")?.value || "Lucknow, Uttar Pradesh").replace(/\s*\(All \d+ Cities\)/i, "");
      if ($("originLocation")) $("originLocation").value = targetLoc;
      state.originLat = parseFloat($("alertLat")?.value || "26.8467") || 26.8467;
      state.originLon = parseFloat($("alertLon")?.value || "80.9462") || 80.9462;
    }
  }

  function applyOriginPreset(placeStr, lat, lon, countryOpt) {
    if ($("originLocation")) $("originLocation").value = placeStr;
    if (countryOpt && $("originCountry")) $("originCountry").value = countryOpt;
    if (lat && lon) {
      state.originLat = lat;
      state.originLon = lon;
    } else {
      const c = state.locations.coords[placeStr.toLowerCase()];
      if (c) {
        state.originLat = c[0];
        state.originLon = c[1];
      }
    }
    updateTargetMarker();
  }

  function getOneSignalConfig() {
    const appId = ($("onesignalAppId")?.value || localStorage.getItem("pwsb_os_app_id") || DEFAULT_APP_ID).trim();
    const apiKey = ($("onesignalApiKey")?.value || localStorage.getItem("pwsb_os_api_key") || "").trim();
    return { appId, apiKey };
  }

  async function saveOneSignalConfig() {
    const { appId, apiKey } = getOneSignalConfig();
    if (appId) localStorage.setItem("pwsb_os_app_id", appId);
    if (apiKey) localStorage.setItem("pwsb_os_api_key", apiKey);
    try {
      const res = await fetch("/api/config", {
        method: "POST",
        headers: { "Content-Type": "application/json" },
        body: JSON.stringify({ appId, apiKey })
      });
      const data = await res.json();
      setText("configStatus", data.onesignal_ready ? "Saved & OneSignal Ready." : "Saved (add REST API Key for push).");
      refreshImdStatus();
    } catch (_) {
      setText("configStatus", "Failed to save config.");
    }
  }

  function initMap() {
    if (state.map || typeof L === "undefined" || !$("liveMap")) return;

    const gmapRoad = L.tileLayer("https://{s}.google.com/vt/lyrs=m&hl=en&gl=IN&x={x}&y={y}&z={z}", {
      maxZoom: 20,
      subdomains: ["mt0", "mt1", "mt2", "mt3"],
      attribution: "Google Maps"
    });
    const gmapHybrid = L.tileLayer("https://{s}.google.com/vt/lyrs=y&hl=en&gl=IN&x={x}&y={y}&z={z}", {
      maxZoom: 20,
      subdomains: ["mt0", "mt1", "mt2", "mt3"],
      attribution: "Google Maps Satellite"
    });
    const gmapTerrain = L.tileLayer("https://{s}.google.com/vt/lyrs=p&hl=en&gl=IN&x={x}&y={y}&z={z}", {
      maxZoom: 20,
      subdomains: ["mt0", "mt1", "mt2", "mt3"],
      attribution: "Google Maps Terrain"
    });

    state.gmapLayers = { road: gmapRoad, hybrid: gmapHybrid, terrain: gmapTerrain };
    state.activeGmapLayer = gmapRoad;

    state.map = L.map("liveMap", { layers: [gmapRoad] }).setView([26.8467, 80.9462], 6);

    const switchGmap = (mode) => {
      if (!state.map || !state.gmapLayers[mode]) return;
      state.map.removeLayer(state.activeGmapLayer);
      state.activeGmapLayer = state.gmapLayers[mode];
      state.activeGmapLayer.addTo(state.map);
      ["btnGmapRoad", "btnGmapHybrid", "btnGmapTerrain"].forEach((id) => $(id)?.classList.remove("active"));
      if (mode === "hybrid") $("btnGmapHybrid")?.classList.add("active");
      else if (mode === "terrain") $("btnGmapTerrain")?.classList.add("active");
      else $("btnGmapRoad")?.classList.add("active");
    };
    $("btnGmapRoad")?.addEventListener("click", () => switchGmap("road"));
    $("btnGmapHybrid")?.addEventListener("click", () => switchGmap("hybrid"));
    $("btnGmapTerrain")?.addEventListener("click", () => switchGmap("terrain"));
    $("btnCenterTargetMap")?.addEventListener("click", () => updateTargetMarker(true));

    state.activeLayer = L.layerGroup().addTo(state.map);
    state.imdLayer = L.layerGroup().addTo(state.map);
    state.quakeLayer = L.layerGroup().addTo(state.map);

    syncRadiusAndMagnitude($("alertRadiusSlider")?.value || 250, { flyMap: false });

    state.map.on("click", (e) => {
      const lat = Number(e.latlng.lat.toFixed(4));
      const lon = Number(e.latlng.lng.toFixed(4));
      const near = nearestIndianPlace(lat, lon);
      const scope = getSelectedScope();

      if (scope === "state" && near.state) {
        if ($("targetStateInput")) $("targetStateInput").value = near.state;
        applyScopeUi();
      } else if (scope === "city" && near.city) {
        if ($("targetCityInput")) $("targetCityInput").value = near.city;
        applyScopeUi();
      } else {
        if ($("alertLat")) $("alertLat").value = lat;
        if ($("alertLon")) $("alertLon").value = lon;
        if ($("alertLocation")) $("alertLocation").value = near.dist < 2.5 ? near.label : `${lat}, ${lon}`;
        updateTargetMarker(false);
      }
    });

    // Live Radius Slider -> updates Radius km, Google Map circle, and auto-calculates Earthquake Magnitude
    $("alertRadiusSlider")?.addEventListener("input", (e) => {
      syncRadiusAndMagnitude(e.target.value, { updateSlider: false, updateNumber: true, updateMag: true, flyMap: false });
    });
    $("alertRadius")?.addEventListener("input", (e) => {
      syncRadiusAndMagnitude(e.target.value, { updateSlider: true, updateNumber: false, updateMag: true, flyMap: false });
    });
    document.querySelectorAll(".preset-chip").forEach((btn) => {
      btn.addEventListener("click", () => {
        const r = Number(btn.getAttribute("data-radius") || "100");
        syncRadiusAndMagnitude(r, { updateSlider: true, updateNumber: true, updateMag: true, flyMap: true });
      });
    });

    ["alertLat", "alertLon"].forEach((id) => {
      $(id)?.addEventListener("change", () => updateTargetMarker(true));
    });
  }

  function getAdminAlertIconHtml(typeRaw, sevRaw, titleRaw) {
    const t = String(typeRaw || "").toLowerCase();
    const s = String(sevRaw || "").toLowerCase();
    const hay = `${t} ${String(titleRaw || "").toLowerCase()}`;

    if (t.includes("earthquake") || t.includes("tsunami") || t.includes("seismic")) {
      return `<div class="admin-alert-badge" style="background:#dc2626;"><svg width="18" height="18" viewBox="0 0 24 24"><polyline points="2,13 6.5,13 9,6 12,19 15,8 17.5,13 22,13" fill="none" stroke="#ffffff" stroke-width="2.5" stroke-linecap="round" stroke-linejoin="round"/></svg></div>`;
    }
    if (hay.includes("snow") || hay.includes("avalanche")) {
      return `<div class="admin-alert-badge" style="background:#0284c7;"><svg width="18" height="18" viewBox="0 0 24 24"><path d="M12 2v20M4.93 6.93l14.14 10.14M19.07 6.93L4.93 17.07M2 12h20" stroke="#ffffff" stroke-width="2.2" stroke-linecap="round"/></svg></div>`;
    }
    if (hay.includes("cold") || hay.includes("fog") || hay.includes("mist")) {
      return `<div class="admin-alert-badge" style="background:#0284c7;"><svg width="18" height="18" viewBox="0 0 24 24"><path d="M12 3v9M8 7.5h8M9.2 4.7l5.6 5.6M14.8 4.7l-5.6 5.6" stroke="#ffffff" stroke-width="2" stroke-linecap="round"/><path d="M4 15.5h16M6.5 19h11" stroke="#bae6fd" stroke-width="2.2" stroke-linecap="round"/></svg></div>`;
    }
    if (hay.includes("thunder") || hay.includes("lightning") || hay.includes("squall") || hay.includes("hail")) {
      const bg = (s === "extreme" || s === "severe") ? "#ea580c" : "#d97706";
      return `<div class="admin-alert-badge" style="background:${bg};"><svg width="18" height="18" viewBox="0 0 24 24"><path d="M6.5 15.5h10a3.5 3.5 0 0 0 .4-6.97A5.2 5.2 0 0 0 6.8 9.6 3.3 3.3 0 0 0 6.5 15.5z" fill="#ffffff"/><path d="M12.5 14.5l-2 4h2.5l-1 3.5 3.5-4.5h-2.3l1.3-3z" fill="#facc15"/></svg></div>`;
    }
    if (hay.includes("rain") || hay.includes("shower") || hay.includes("drizzle")) {
      const bg = (s === "extreme" || s === "severe") ? "#1d4ed8" : "#0284c7";
      return `<div class="admin-alert-badge" style="background:${bg};"><svg width="18" height="18" viewBox="0 0 24 24"><path d="M6.5 14h10.5a3.5 3.5 0 0 0 .4-6.97A5.2 5.2 0 0 0 6.8 8.1 3.3 3.3 0 0 0 6.5 14z" fill="#ffffff"/><path d="M8.5 16.5l-1 3.5M12.5 16.5l-1 3.5M16.5 16.5l-1 3.5" stroke="#bae6fd" stroke-width="2" stroke-linecap="round"/></svg></div>`;
    }
    if (hay.includes("flood")) {
      return `<div class="admin-alert-badge" style="background:#1e40af;"><svg width="18" height="18" viewBox="0 0 24 24"><path d="M3 10c2 0 2-2 4-2s2 2 4 2 2-2 4-2 2 2 4 2M3 15c2 0 2-2 4-2s2 2 4 2 2-2 4-2 2 2 4 2" fill="none" stroke="#ffffff" stroke-width="2.2" stroke-linecap="round"/></svg></div>`;
    }
    if (hay.includes("heat")) {
      return `<div class="admin-alert-badge" style="background:#ea580c;"><svg width="18" height="18" viewBox="0 0 24 24"><circle cx="12" cy="12" r="5" fill="#fde047"/><path d="M12 2v2.6M12 19.4V22M2 12h2.6M19.4 12H22M4.9 4.9l1.9 1.9M17.2 17.2l1.9 1.9M19.1 4.9l-1.9 1.9M6.8 17.2l-1.9 1.9" stroke="#ffffff" stroke-width="2.2" stroke-linecap="round"/></svg></div>`;
    }
    if (hay.includes("cyclone")) {
      return `<div class="admin-alert-badge" style="background:#dc2626;"><svg width="18" height="18" viewBox="0 0 24 24"><path d="M12 5a7 7 0 0 1 6.7 5M12 19a7 7 0 0 1-6.7-5" fill="none" stroke="#ffffff" stroke-width="2.3" stroke-linecap="round"/><circle cx="12" cy="12" r="3" fill="none" stroke="#fde047" stroke-width="2.2"/></svg></div>`;
    }
    if (hay.includes("wind") || hay.includes("landslide") || hay.includes("weather") || hay.includes("advisory")) {
      return `<div class="admin-alert-badge" style="background:#0284c7;"><svg width="18" height="18" viewBox="0 0 24 24"><circle cx="9" cy="8.5" r="3.6" fill="#fde047"/><path d="M7.5 18h9.5a3.2 3.2 0 0 0 .3-6.38A4.6 4.6 0 0 0 8.2 12.6 2.9 2.9 0 0 0 7.5 18z" fill="#ffffff"/></svg></div>`;
    }
    return `<div class="admin-alert-badge" style="background:#facc15;border-color:#0f172a;"><svg width="18" height="18" viewBox="0 0 24 24"><path d="M12 3L22 20H2L12 3z" fill="#facc15" stroke="#0f172a" stroke-width="1.8" stroke-linejoin="round"/><rect x="11" y="8.5" width="2" height="5.5" rx="1" fill="#0f172a"/><circle cx="12" cy="17" r="1.3" fill="#0f172a"/></svg></div>`;
  }

  function createAdminPinIcon(pinColor, tagText, bgHex) {
    return L.divIcon({
      className: "pwsb-admin-div-icon",
      html: `<div class="admin-pin-wrap"><span class="admin-pin-tag" style="background:${bgHex};">${escapeHtml(tagText)}</span><svg width="30" height="36" viewBox="0 0 24 28"><path d="M12 1C7.03 1 3 5.03 3 10c0 6.75 9 16.5 9 16.5S21 16.75 21 10c0-4.97-4.03-9-9-9z" fill="${pinColor}" stroke="#ffffff" stroke-width="2"/><circle cx="12" cy="10" r="3.4" fill="#ffffff"/></svg></div>`,
      iconSize: [150, 56],
      iconAnchor: [75, 53],
      popupAnchor: [0, -48]
    });
  }

  function updateTargetMarker(flyToTarget = false) {
    if (!state.map) return;
    const lat = parseFloat($("alertLat")?.value || "26.8467") || 26.8467;
    const lon = parseFloat($("alertLon")?.value || "80.9462") || 80.9462;
    const radiusKm = parseFloat($("alertRadius")?.value || "250") || 0;
    const magStr = ($("quakeMagnitude")?.value || "").trim();
    const shortTarget = ($("alertLocation")?.value || "Target Zone").split("(")[0].trim();

    if (state.targetMarker) state.map.removeLayer(state.targetMarker);
    if (state.targetCircle) state.map.removeLayer(state.targetCircle);
    if (state.originMarker) state.map.removeLayer(state.originMarker);

    const popupText = `<strong>${escapeHtml($("alertLocation")?.value || "India")}</strong><br/>Radius: <b>${radiusKm} km</b>${magStr ? ` • Est. Magnitude: <b>M ${escapeHtml(magStr)}</b>` : ""}`;
    state.targetMarker = L.marker([lat, lon], {
      icon: createAdminPinIcon("#ea4335", `📍 ${shortTarget}`, "#b91c1c"),
      zIndexOffset: 900
    }).addTo(state.map).bindPopup(popupText);

    if (radiusKm > 0) {
      state.targetCircle = L.circle([lat, lon], {
        radius: radiusKm * 1000,
        color: "#ea4335",
        weight: 2,
        fillColor: "#ea4335",
        fillOpacity: 0.14
      }).addTo(state.map);
    }

    if (Math.abs(state.originLat - lat) > 0.05 || Math.abs(state.originLon - lon) > 0.05) {
      state.originMarker = L.marker([state.originLat, state.originLon], {
        icon: createAdminPinIcon("#1d4ed8", "📍 Epicenter", "#1e40af"),
        zIndexOffset: 880
      }).addTo(state.map).bindPopup(`Epicenter / Origin: ${escapeHtml($("originLocation")?.value || "")}`);
    }

    if (flyToTarget) {
      if (state.targetCircle && radiusKm > 0) {
        try {
          state.map.fitBounds(state.targetCircle.getBounds(), { padding: [36, 36], maxZoom: 11 });
          return;
        } catch (_) {}
      }
      state.map.setView([lat, lon], 7);
    }
  }

  function renderMapLayers() {
    if (!state.map) return;
    if (state.activeLayer) state.activeLayer.clearLayers();
    state.imdLayer.clearLayers();
    state.quakeLayer.clearLayers();

    // 1. Live Active PWSB Alerts with Disaster-Type Badges (Earthquake / Weather / Warning-Crisis)
    (state.activeAlerts || []).forEach((a) => {
      const lat = Number(a.target_lat || a.origin_lat || 0);
      const lon = Number(a.target_lon || a.origin_lon || 0);
      if (!lat || !lon) return;
      const icon = L.divIcon({
        className: "pwsb-admin-div-icon",
        html: getAdminAlertIconHtml(a.disaster_type, a.severity, a.title),
        iconSize: [32, 32],
        iconAnchor: [16, 16],
        popupAnchor: [0, -15]
      });
      L.marker([lat, lon], { icon, zIndexOffset: 750 })
        .bindPopup(`<strong>${escapeHtml(a.title || "Active Alert")}</strong><br/>${escapeHtml(a.disaster_type || "")} • ${escapeHtml(a.severity || "")}<br/>${escapeHtml(a.location || "")}`)
        .addTo(state.activeLayer);
    });

    // 2. Live IMD Weather Warnings with Weather Badge
    state.imdAlerts.forEach((a) => {
      if (!a.lat || !a.lon) return;
      const icon = L.divIcon({
        className: "pwsb-admin-div-icon",
        html: getAdminAlertIconHtml(a.disaster_type || "Weather Advisory", a.severity || "Severe", a.title),
        iconSize: [32, 32],
        iconAnchor: [16, 16],
        popupAnchor: [0, -15]
      });
      L.marker([a.lat, a.lon], { icon })
        .bindPopup(`<strong>${escapeHtml(a.title)}</strong><br/>${escapeHtml(a.area)}<br/>Source: IMD`)
        .addTo(state.imdLayer);

      L.circle([a.lat, a.lon], {
        radius: (a.radius_km || 120) * 1000,
        color: "#0284c7",
        weight: 1.3,
        fillColor: "#0284c7",
        fillOpacity: 0.11
      }).addTo(state.imdLayer);
    });

    // 3. Live USGS Earthquakes with Earthquake Seismic Wave Badge
    state.quakes.forEach((q) => {
      const icon = L.divIcon({
        className: "pwsb-admin-div-icon",
        html: getAdminAlertIconHtml("Earthquake", q.mag >= 5 ? "Extreme" : "Severe"),
        iconSize: [32, 32],
        iconAnchor: [16, 16],
        popupAnchor: [0, -15]
      });
      L.marker([q.lat, q.lon], { icon })
        .bindPopup(`<strong>M${q.mag.toFixed(1)} Earthquake</strong><br/>${escapeHtml(q.place)}<br/>Depth: ${q.depth.toFixed(1)} km • ${escapeHtml(q.timeStr)}`)
        .addTo(state.quakeLayer);
    });
  }

  function buildManualPayload() {
    const { appId } = getOneSignalConfig();
    const scope = getSelectedScope();
    const title = ($("alertTitle")?.value || "PWSB Live Alert").trim();
    const message = ($("alertMessage")?.value || "Emergency alert issued.").trim();
    const disasterType = ($("disasterType")?.value || "Heavy Rain").trim();
    const severity = ($("alertSeverity")?.value || "Severe").trim();
    const location = ($("alertLocation")?.value || "Uttar Pradesh (All Cities)").trim();
    const lat = parseFloat($("alertLat")?.value || "26.8467") || 26.8467;
    const lon = parseFloat($("alertLon")?.value || "80.9462") || 80.9462;
    const radiusKm = parseFloat($("alertRadius")?.value || "0") || 0;
    const fullScreen = Boolean($("fullScreenAlert")?.checked);
    const hours = parseFloat($("alertDurationHours")?.value || "6") || 6;

    const originPlace = ($("originLocation")?.value || location).trim();
    const originCountry = ($("originCountry")?.value || "India (Same State/City)").trim();
    const magnitude = ($("quakeMagnitude")?.value || "").trim();
    const depth = ($("quakeDepth")?.value || "").trim();

    let targetState = "";
    let targetCity = "";
    let coveredCities = [];
    if (scope === "state") {
      const stObj = findStateEntry($("targetStateInput")?.value || "");
      targetState = stObj ? stObj.name : ($("targetStateInput")?.value || "").trim();
      coveredCities = stObj ? (stObj.cities || []) : [];
    } else if (scope === "city") {
      const ctObj = findCityEntry($("targetCityInput")?.value || "");
      targetCity = ctObj ? ctObj.city : ($("targetCityInput")?.value || "").trim();
      targetState = ctObj ? ctObj.state : ($("cityParentState")?.value || "").trim();
      coveredCities = targetCity ? [targetCity] : [];
    }

    const now = Date.now();
    const alertId = `pwsb_${now}`;
    const expiresAtMs = now + hours * 3600 * 1000;
    const soundType = disasterType === "Earthquake" || disasterType === "Tsunami" ? "siren_earthquake" : "alert_weather";
    const originLabel = originCountry.includes("Same State")
      ? originPlace
      : `${originPlace} [${originCountry}]`;

    const activeRecord = {
      alert_id: alertId,
      title,
      message,
      disaster_type: disasterType,
      severity,
      full_screen: fullScreen,
      location: `Target: ${location}`,
      origin_location: originLabel,
      origin_country: originCountry,
      magnitude,
      depth,
      affected_areas: location,
      target_mode: scope,
      target_state: targetState,
      target_city: targetCity,
      covered_cities: coveredCities,
      target_lat: lat,
      target_lon: lon,
      origin_lat: state.originLat,
      origin_lon: state.originLon,
      radius_km: radiusKm,
      issued_at_ms: now,
      expires_at_ms: expiresAtMs
    };

    const oneSignalPayload = {
      app_id: appId,
      target_channel: "push",
      included_segments: ["All"],
      headings: { en: title },
      contents: { en: message },
      priority: 10,
      data: {
        action: "issue_alert",
        alert_id: alertId,
        full_screen: fullScreen,
        disaster_type: disasterType,
        severity,
        magnitude,
        depth,
        location: `Target: ${location}`,
        origin_location: originLabel,
        origin_country: originCountry,
        affected_areas: location,
        target_mode: scope,
        target_state: targetState,
        target_city: targetCity,
        target_value: scope === "city" ? targetCity : (scope === "state" ? targetState : ""),
        covered_cities: coveredCities,
        sound_type: soundType,
        target_lat: lat,
        target_lon: lon,
        origin_lat: state.originLat,
        origin_lon: state.originLon,
        radius_km: radiusKm,
        issued_at_ms: now,
        expires_at_ms: expiresAtMs
      }
    };

    return { activeRecord, oneSignalPayload };
  }

  async function dispatchAlertRecords(activeRecord, oneSignalPayload) {
    const { apiKey } = getOneSignalConfig();
    await fetch("/api/active-alerts", {
      method: "POST",
      headers: { "Content-Type": "application/json" },
      body: JSON.stringify(activeRecord)
    });

    if (oneSignalPayload.app_id && apiKey) {
      const res = await fetch("/api/onesignal", {
        method: "POST",
        headers: {
          "Content-Type": "application/json",
          "Authorization": `Key ${apiKey}`
        },
        body: JSON.stringify(oneSignalPayload)
      });
      if (!res.ok) {
        const errText = await res.text();
        throw new Error(`OneSignal error (${res.status}): ${errText}`);
      }
    }
    await loadActiveAlerts();
    loadAlertHistory();
  }

  async function publishManualAlert(e) {
    if (e) e.preventDefault();
    setText("publishStatus", "Publishing alert to Mobile & TV...");
    try {
      const { activeRecord, oneSignalPayload } = buildManualPayload();
      await dispatchAlertRecords(activeRecord, oneSignalPayload);
      setText("publishStatus", `Published! Target: ${activeRecord.affected_areas} | Origin: ${activeRecord.origin_location}`);
    } catch (err) {
      setText("publishStatus", err.message || "Failed to publish alert.");
    }
  }

  async function loadScheduledAlerts() {
    try {
      const res = await fetch("/api/scheduled-alerts");
      if (!res.ok) return;
      const jobs = await res.json();
      const box = $("scheduledAlertsList");
      if (!box) return;
      if (!Array.isArray(jobs) || !jobs.length) {
        box.innerHTML = "<div class='muted'>No scheduled alerts right now.</div>";
        return;
      }
      box.innerHTML = jobs.map((j) => {
        const rec = j.active_record || {};
        const isPending = j.status === "pending";
        const badge = isPending
          ? `<span class="tag tag-moderate">PENDING AUTO-SEND</span>`
          : `<span class="tag tag-present">SENT (${escapeHtml(j.sent_label || "Done")})</span>`;
        const cancelBtn = isPending
          ? `<button type="button" class="btn btn-outline-red" onclick="window.cancelScheduledAlert('${escapeHtml(j.schedule_id)}')">Cancel</button>`
          : "";
        return `
          <div class="alert-row ${isPending ? "" : "row-present"}">
            <div class="alert-row-body">
              <div class="alert-row-title">
                ${badge}
                <span class="tag ${sevTagClass(rec.severity)}">${escapeHtml(rec.disaster_type || "Alert")}</span>
                ${escapeHtml(rec.title || "Scheduled Alert")}
              </div>
              <div class="alert-row-meta">
                Scheduled For: <strong>${escapeHtml(j.scheduled_label || new Date(j.scheduled_at_ms).toLocaleString("en-IN"))}</strong>
                • Target: ${escapeHtml(rec.affected_areas || rec.location || "India")}
                • Flash: ${rec.full_screen ? "ON" : "OFF"}
              </div>
            </div>
            ${cancelBtn}
          </div>
        `;
      }).join("");
    } catch (_) {}
  }

  async function scheduleManualAlert() {
    const dtVal = ($("scheduleDateTime")?.value || "").trim();
    if (!dtVal) {
      setText("publishStatus", "Pehle Schedule Date & Time select karein.");
      return;
    }
    const scheduledAtMs = new Date(dtVal).getTime();
    if (!Number.isFinite(scheduledAtMs) || scheduledAtMs <= Date.now() - 10000) {
      setText("publishStatus", "Aage ka (future) Date & Time select karein.");
      return;
    }
    setText("publishStatus", "Scheduling alert on server...");
    try {
      const { activeRecord, oneSignalPayload } = buildManualPayload();
      const hours = parseFloat($("alertDurationHours")?.value || "6") || 6;
      const res = await fetch("/api/scheduled-alerts", {
        method: "POST",
        headers: { "Content-Type": "application/json" },
        body: JSON.stringify({
          scheduled_at_ms: scheduledAtMs,
          duration_ms: Math.round(hours * 3600 * 1000),
          active_record: activeRecord,
          onesignal_payload: oneSignalPayload
        })
      });
      const data = await res.json();
      if (!res.ok || !data.ok) {
        throw new Error(data.error || "Failed to schedule alert.");
      }
      setText("publishStatus", `Scheduled! Auto-send at: ${data.job?.scheduled_label || new Date(scheduledAtMs).toLocaleString("en-IN")}`);
      loadScheduledAlerts();
    } catch (err) {
      setText("publishStatus", err.message || "Failed to schedule alert.");
    }
  }

  window.cancelScheduledAlert = async (scheduleId) => {
    await fetch("/api/scheduled-alerts/cancel", {
      method: "POST",
      headers: { "Content-Type": "application/json" },
      body: JSON.stringify({ schedule_id: scheduleId })
    }).catch(() => {});
    loadScheduledAlerts();
  };

  async function loadActiveAlerts() {
    try {
      const res = await fetch("/api/active-alerts");
      if (!res.ok) return;
      state.activeAlerts = await res.json();
      renderMapLayers();
      const box = $("activeAlertsList");
      if (!box) return;
      if (!state.activeAlerts.length) {
        box.innerHTML = "<div class='muted'>No active live banners right now.</div>";
        return;
      }
      box.innerHTML = state.activeAlerts.map((a) => `
        <div class="alert-row">
          <div class="alert-row-body">
            <div class="alert-row-title">
              <span class="tag ${sevTagClass(a.severity)}">${escapeHtml(a.severity || "Alert")}</span>
              ${escapeHtml(a.title)}
            </div>
            <div class="alert-row-meta">
              ${escapeHtml(a.location || "India")} • Origin: ${escapeHtml(a.origin_location || a.location || "India")} • Mode: ${escapeHtml((a.target_mode || "all").toUpperCase())}
            </div>
          </div>
          <button type="button" class="btn btn-outline-red" onclick="window.revokeAlert('${escapeHtml(a.alert_id)}')">Revoke</button>
        </div>
      `).join("");
    } catch (_) {}
  }

  window.revokeAlert = async (alertId) => {
    await fetch("/api/active-alerts/revoke", {
      method: "POST",
      headers: { "Content-Type": "application/json" },
      body: JSON.stringify({ alert_id: alertId })
    }).catch(() => {});
    loadActiveAlerts();
    loadAlertHistory();
  };

  async function refreshImdStatus() {
    try {
      const res = await fetch("/api/imd-status");
      if (!res.ok) return;
      const data = await res.json();
      const st = data.status || {};
      const pill = $("pillOneSignal");
      if (pill) {
        pill.textContent = data.onesignal_ready ? "OneSignal Ready" : "OneSignal Key Missing";
        pill.className = data.onesignal_ready ? "pill pill-green" : "pill pill-slate";
      }
      if ($("chkImdAutoPush")) $("chkImdAutoPush").checked = st.auto_push_enabled !== false;
      setText(
        "imdWatcherStatus",
        `24/7 IMD Watcher: ${st.watcher_active ? "Active" : "Idle"} | Last Check: ${st.last_checked || "-"} | Map Zones: ${state.imdAlerts.length} | Auto-Pushed: ${st.auto_pushed || 0}`
      );
    } catch (_) {}
  }

  async function triggerImdLevelTest(level) {
    const scope = getSelectedScope();
    const targetState = ($("targetStateInput")?.value || "Uttar Pradesh").trim();
    const targetCity = ($("targetCityInput")?.value || "Lucknow").trim();
    const hazard = ($("disasterType")?.value || "Dense Fog / Heavy Rain").trim();
    try {
      const res = await fetch("/api/imd/simulate", {
        method: "POST",
        headers: { "Content-Type": "application/json" },
        body: JSON.stringify({
          level,
          disaster_type: hazard,
          target_mode: scope === "state" ? "state" : "city",
          target_state: targetState,
          target_city: targetCity
        })
      });
      const data = await res.json();
      await loadActiveAlerts();
      alert(
        level === "red"
          ? `IMD RED WARNING sent for ${data.alert?.affected_areas}: Notification + Full-Screen Flash + Home Banner!`
          : `IMD ORANGE ALERT sent for ${data.alert?.affected_areas}: Normal Notification + Home Banner (No Full-Screen)!`
      );
    } catch (err) {
      alert("Test failed: " + err);
    }
  }

  async function syncImdAlerts(force = false) {
    try {
      const res = await fetch(force ? "/api/imd/sync-now" : "/api/imd-alerts");
      if (!res.ok) return;
      const payload = await res.json();
      state.imdAlerts = Array.isArray(payload) ? payload : (payload.alerts || []);
      renderImdAlertsList();
      renderMapLayers();
      refreshImdStatus();
      loadAlertHistory();
    } catch (_) {}
  }

  function renderImdAlertsList() {
    const box = $("imdAlertsList");
    if (!box) return;
    if (!state.imdAlerts.length) {
      box.innerHTML = "<div class='muted'>No active IMD warnings in RSS feed right now.</div>";
      return;
    }
    box.innerHTML = state.imdAlerts.slice(0, 25).map((item, idx) => `
      <div class="alert-row">
        <div class="alert-row-body">
          <div class="alert-row-title">
            <span class="tag ${sevTagClass(item.severity)}">${escapeHtml(item.disaster_type || "Weather")}</span>
            ${escapeHtml(item.title)}
          </div>
          <div class="alert-row-meta">Area: ${escapeHtml(item.area || item.place_label || "India")} • ${escapeHtml(item.pubDate || "Live")}</div>
        </div>
        <button type="button" class="btn btn-dark" onclick="window.pushImdItem(${idx})">Push to PWSB</button>
      </div>
    `).join("");
  }

  window.pushImdItem = async (idx) => {
    const item = state.imdAlerts[idx];
    if (!item) return;
    const { appId } = getOneSignalConfig();
    const now = Date.now();
    const alertId = `imd_push_${now}`;
    const expiresAtMs = now + 6 * 3600 * 1000;
    const area = item.area || item.place_label || "India";
    const tMode = item.target_state ? "state" : "geo";
    const isFlash = Boolean(item.full_screen) ||
      String(item.severity || "").toLowerCase() === "extreme" ||
      /red\s*(warning|alert)/i.test(`${item.title || ""} ${item.description || ""}`);
    const activeRecord = {
      alert_id: alertId,
      title: `IMD Alert: ${item.title}`,
      message: item.description || item.title,
      disaster_type: item.disaster_type || "Weather Advisory",
      severity: item.severity || "Severe",
      full_screen: isFlash,
      location: `Target: ${area}`,
      origin_location: area,
      affected_areas: area,
      target_mode: tMode,
      target_state: item.target_state || "",
      covered_cities: item.covered_cities || [],
      target_lat: item.lat || 22.5937,
      target_lon: item.lon || 78.9629,
      radius_km: item.radius_km || 140,
      issued_at_ms: now,
      expires_at_ms: expiresAtMs
    };
    const oneSignalPayload = {
      app_id: appId,
      target_channel: "push",
      included_segments: ["All"],
      headings: { en: activeRecord.title.slice(0, 95) },
      contents: { en: activeRecord.message.slice(0, 220) },
      priority: 10,
      data: {
        action: "issue_alert",
        alert_id: alertId,
        full_screen: isFlash,
        disaster_type: activeRecord.disaster_type,
        severity: activeRecord.severity,
        location: activeRecord.location,
        origin_location: area,
        affected_areas: area,
        target_mode: tMode,
        target_state: item.target_state || "",
        covered_cities: item.covered_cities || [],
        sound_type: "alert_weather",
        target_lat: activeRecord.target_lat,
        target_lon: activeRecord.target_lon,
        radius_km: activeRecord.radius_km,
        issued_at_ms: now,
        expires_at_ms: expiresAtMs
      }
    };
    try {
      await dispatchAlertRecords(activeRecord, oneSignalPayload);
      alert("IMD Alert pushed to Mobile & TV via PWSB!");
    } catch (err) {
      alert(err.message);
    }
  };

  async function triggerUsgsQuakeTest() {
    const scope = getSelectedScope();
    const targetState = ($("targetStateInput")?.value || "Uttar Pradesh").trim();
    const targetCity = ($("targetCityInput")?.value || "Lucknow").trim();
    const mag = parseFloat($("quakeMagnitude")?.value || "5.2") || 5.2;
    try {
      const res = await fetch("/api/earthquakes/simulate", {
        method: "POST",
        headers: { "Content-Type": "application/json" },
        body: JSON.stringify({
          magnitude: mag,
          target_mode: scope === "all" ? "all" : (scope === "state" ? "state" : "city"),
          target_state: targetState,
          target_city: targetCity
        })
      });
      const data = await res.json();
      await loadActiveAlerts();
      alert(`USGS Auto-Earthquake Flash Alert sent for ${data.alert?.affected_areas} (M${mag.toFixed(1)})!`);
    } catch (err) {
      alert("USGS Quake test failed: " + err);
    }
  }

  async function refreshUsgsStatus() {
    try {
      const res = await fetch("/api/earthquakes/status");
      if (!res.ok) return;
      const data = await res.json();
      const st = data.status || {};
      const lastEv = st.last_event ? ` • Last Alert: ${st.last_event}` : "";
      setText(
        "usgsWatcherStatus",
        `24/7 USGS Earthquake API Auto-Watcher: Active • Checked: ${st.last_checked || "Now"} • Events: ${st.feed_count || 0} • Auto-Pushed: ${st.auto_pushed || 0}${lastEv}`
      );
    } catch (_) {}
  }

  async function loadEarthquakes() {
    try {
      await fetch("/api/earthquakes/sync-now", { method: "POST" }).catch(() => {});
      refreshUsgsStatus();
      const res = await fetch("/api/earthquakes");
      if (!res.ok) return;
      const geo = await res.json();
      const features = geo.features || [];
      state.quakes = features.slice(0, 25).map((f, i) => {
        const p = f.properties || {};
        const c = (f.geometry && f.geometry.coordinates) || [78.9629, 22.5937, 10];
        const place = p.place || "South Asia Region";
        const isIndia = /india|andaman|nicobar|lakshadweep|jammu|kashmir|ladakh|himachal|uttarakhand|sikkim|assam|gujarat|manipur|meghalaya|delhi/i.test(place);
        const t = p.time ? new Date(p.time).toLocaleString() : "Recent";
        return {
          id: f.id || `eq_${i}`,
          mag: Number(p.mag || 0),
          place,
          isIndia,
          lat: Number(c[1] || 22.5937),
          lon: Number(c[0] || 78.9629),
          depth: Number(c[2] || 10),
          timeStr: t
        };
      });
      renderQuakesList();
      renderMapLayers();
      loadAlertHistory();
    } catch (_) {}
  }

  function renderQuakesList() {
    const box = $("quakeAlertsList");
    if (!box) return;
    if (!state.quakes.length) {
      box.innerHTML = "<div class='muted'>No recent regional earthquakes found in feed.</div>";
      return;
    }
    box.innerHTML = state.quakes.map((q, idx) => `
      <div class="alert-row">
        <div class="alert-row-body">
          <div class="alert-row-title">
            <span class="tag ${q.mag >= 5 ? "tag-extreme" : (q.mag >= 4 ? "tag-severe" : "tag-moderate")}">M${q.mag.toFixed(1)}</span>
            <span class="tag ${q.isIndia ? "tag-advisory" : "tag-moderate"}">${q.isIndia ? "India" : "Cross-Border"}</span>
            ${escapeHtml(q.place)}
          </div>
          <div class="alert-row-meta">Depth: ${q.depth.toFixed(1)} km • ${escapeHtml(q.timeStr)}</div>
        </div>
        <div class="alert-row-btns">
          <button type="button" class="btn btn-outline" onclick="window.loadQuakeIntoForm(${idx})">Load in Form</button>
          <button type="button" class="btn btn-red" onclick="window.pushQuakeItem(${idx}, true)">Push All India</button>
        </div>
      </div>
    `).join("");
  }

  window.loadQuakeIntoForm = (idx) => {
    const q = state.quakes[idx];
    if (!q) return;
    const eqCopy = buildEarthquakeDefaultCopy(q.mag);
    if ($("disasterType")) $("disasterType").value = "Earthquake";
    if ($("alertTitle")) $("alertTitle").value = eqCopy.title;
    if ($("alertMessage")) $("alertMessage").value = eqCopy.message;
    if ($("alertSeverity")) $("alertSeverity").value = eqCopy.severity;
    if ($("fullScreenAlert")) $("fullScreenAlert").checked = true;
    if ($("quakeMagnitude")) $("quakeMagnitude").value = q.mag.toFixed(1);
    if ($("quakeDepth")) $("quakeDepth").value = `${q.depth.toFixed(1)} km`;
    applyOriginPreset(q.place, q.lat, q.lon, q.isIndia ? "India (Other State)" : "Nepal");
    $("alertForm")?.scrollIntoView({ behavior: "smooth" });
  };

  window.pushQuakeItem = async (idx, allIndia = true) => {
    const q = state.quakes[idx];
    if (!q) return;
    const { appId } = getOneSignalConfig();
    const now = Date.now();
    const alertId = `eq_push_${now}`;
    const expiresAtMs = now + 30 * 60 * 1000;
    const eqCopy = buildEarthquakeDefaultCopy(q.mag);
    const sev = eqCopy.severity;
    const activeRecord = {
      alert_id: alertId,
      title: eqCopy.title,
      message: eqCopy.message,
      disaster_type: "Earthquake",
      severity: sev,
      magnitude: q.mag.toFixed(1),
      location: allIndia ? "Target: All India" : `Origin: ${q.place}`,
      origin_location: q.place,
      affected_areas: allIndia ? "All India" : q.place,
      target_mode: allIndia ? "all" : "geo",
      target_lat: q.lat,
      target_lon: q.lon,
      origin_lat: q.lat,
      origin_lon: q.lon,
      radius_km: allIndia ? 0 : 250,
      issued_at_ms: now,
      expires_at_ms: expiresAtMs
    };
    const oneSignalPayload = {
      app_id: appId,
      target_channel: "push",
      included_segments: ["All"],
      headings: { en: activeRecord.title.slice(0, 95) },
      contents: { en: activeRecord.message.slice(0, 220) },
      priority: 10,
      data: {
        action: "issue_alert",
        alert_id: alertId,
        full_screen: true,
        disaster_type: "Earthquake",
        severity: sev,
        magnitude: q.mag.toFixed(1),
        location: activeRecord.location,
        origin_location: q.place,
        affected_areas: activeRecord.affected_areas,
        target_mode: activeRecord.target_mode,
        sound_type: "siren_earthquake",
        target_lat: q.lat,
        target_lon: q.lon,
        radius_km: activeRecord.radius_km,
        issued_at_ms: now,
        expires_at_ms: expiresAtMs
      }
    };
    try {
      await dispatchAlertRecords(activeRecord, oneSignalPayload);
      alert("Earthquake Flash Alert pushed to Mobile & TV via PWSB!");
    } catch (err) {
      alert(err.message);
    }
  };

  function updateAdminClock() {
    const now = new Date();
    const timeStr = now.toLocaleTimeString("en-IN", {
      hour: "2-digit",
      minute: "2-digit",
      second: "2-digit",
      hour12: true
    });
    const dateStr = now.toLocaleDateString("en-IN", {
      weekday: "short",
      day: "2-digit",
      month: "short",
      year: "numeric"
    });
    setText("adminClockTime", timeStr);
    setText("adminClockDate", dateStr);
  }

  function startAdminClock() {
    updateAdminClock();
    if (!state.clockTimer) {
      state.clockTimer = setInterval(updateAdminClock, 1000);
    }
  }

  function formatHistoryTime(ms, fallbackLabel) {
    if (fallbackLabel) return fallbackLabel;
    if (!ms) return "-";
    try {
      return new Date(Number(ms)).toLocaleString("en-IN", {
        day: "2-digit",
        month: "short",
        year: "numeric",
        hour: "2-digit",
        minute: "2-digit",
        second: "2-digit",
        hour12: true
      });
    } catch (_) {
      return "-";
    }
  }

  async function loadAlertHistory() {
    try {
      const res = await fetch("/api/alert-history");
      if (!res.ok) return;
      const data = await res.json();
      state.alertHistory = Array.isArray(data.items) ? data.items : [];
      const s = data.summary || {};
      setText("statHistTotal", String(s.total ?? state.alertHistory.length));
      setText("statHistPresent", String(s.present ?? 0));
      setText("statHistPast", String(s.past ?? 0));
      setText("statHistQuake", String(s.earthquakes ?? 0));
      setText("statHistImd", String(s.imd ?? 0));
      setText("statHistManual", String(s.manual ?? 0));
      renderAlertHistory();
    } catch (_) {}
  }

  function renderAlertHistory() {
    const box = $("alertHistoryList");
    if (!box) return;
    const statusF = state.historyStatusFilter || "all";
    const catF = state.historyCategoryFilter || "all";
    const q = (state.historySearchQuery || "").trim().toLowerCase();

    const filtered = state.alertHistory.filter((item) => {
      if (statusF !== "all" && item.status !== statusF) return false;
      const cat = String(item.category || "").toLowerCase();
      if (catF === "earthquake" && cat !== "earthquake") return false;
      if (catF === "imd" && cat !== "imd weather") return false;
      if (catF === "manual" && (cat === "earthquake" || cat === "imd weather")) return false;
      if (q) {
        const hay = `${item.title || ""} ${item.message || ""} ${item.location || ""} ${item.origin_location || ""} ${item.disaster_type || ""} ${item.severity || ""} ${item.magnitude || ""} ${item.target_state || ""} ${item.target_city || ""} ${item.status_reason || ""}`.toLowerCase();
        if (!hay.includes(q)) return false;
      }
      return true;
    });

    if (!filtered.length) {
      box.innerHTML = "<div class='muted'>No matching records in permanent history yet.</div>";
      return;
    }

    box.innerHTML = filtered.map((item) => {
      const isPresent = item.status === "present";
      const statusBadge = isPresent
        ? `<span class="tag tag-present">● PRESENT (LIVE)</span>`
        : `<span class="tag tag-past">PAST (ARCHIVED)</span>`;
      const magBadge = item.magnitude
        ? `<span class="tag tag-extreme">M ${escapeHtml(item.magnitude)}</span>`
        : "";
      const catBadge = `<span class="tag tag-advisory">${escapeHtml(item.category || item.disaster_type || "Alert")}</span>`;
      const issuedStr = formatHistoryTime(item.issued_at_ms || item.first_seen_ms, item.issued_label);
      const endedStr = !isPresent && (item.ended_at_ms || item.ended_label)
        ? ` • Cleared/Ended: ${escapeHtml(formatHistoryTime(item.ended_at_ms, item.ended_label))}`
        : "";
      const reasonStr = item.status_reason ? ` • ${escapeHtml(item.status_reason)}` : "";
      const locStr = item.origin_location || item.location || "India";
      return `
        <div class="alert-row ${isPresent ? "row-present" : "row-past"}">
          <div class="alert-row-body">
            <div class="alert-row-title">
              ${statusBadge}
              ${catBadge}
              <span class="tag ${sevTagClass(item.severity)}">${escapeHtml(item.severity || "Alert")}</span>
              ${magBadge}
              ${escapeHtml(item.title || "Disaster Alert")}
            </div>
            <div class="alert-row-meta">
              ${escapeHtml(item.message || "")}
            </div>
            <div class="alert-row-meta">
              Area/Origin: <strong>${escapeHtml(locStr)}</strong> • Source: ${escapeHtml(item.source || "PWSB")} • Issued: ${escapeHtml(issuedStr)}${endedStr}${reasonStr}
            </div>
          </div>
        </div>
      `;
    }).join("");
  }

  function exportHistoryJson() {
    const blob = new Blob([JSON.stringify(state.alertHistory || [], null, 2)], { type: "application/json" });
    const url = URL.createObjectURL(blob);
    const a = document.createElement("a");
    a.href = url;
    a.download = `pwsb-permanent-alert-history-${new Date().toISOString().slice(0, 10)}.json`;
    document.body.appendChild(a);
    a.click();
    a.remove();
    URL.revokeObjectURL(url);
  }

  function lockConsole() {
    $("appShell")?.classList.add("hidden");
    $("loginOverlay")?.classList.remove("hidden");
    if ($("loginPassword")) $("loginPassword").value = "";
    if (state.refreshTimer) {
      clearInterval(state.refreshTimer);
      state.refreshTimer = null;
    }
  }

  function unlockConsole(username) {
    $("loginOverlay")?.classList.add("hidden");
    $("appShell")?.classList.remove("hidden");
    if (username && $("secUsername")) $("secUsername").value = username;

    if (!state.dashboardBooted) {
      state.dashboardBooted = true;
      initMap();
      loadLocationsDirectory();
    }
    setTimeout(() => {
      if (state.map) state.map.invalidateSize();
    }, 150);

    startAdminClock();
    syncImdAlerts(false);
    loadEarthquakes();
    loadActiveAlerts();
    loadAlertHistory();
    loadScheduledAlerts();

    if (!state.refreshTimer) {
      state.refreshTimer = setInterval(() => {
        syncImdAlerts(false);
        loadEarthquakes();
        loadActiveAlerts();
        loadAlertHistory();
        loadScheduledAlerts();
      }, 60000);
    }
  }

  async function initAuthGate() {
    try {
      const res = await fetch("/api/auth");
      if (!res.ok) {
        unlockConsole("");
        return;
      }
      const data = await res.json();
      state.authConfigured = Boolean(data.configured);
      if (!state.authConfigured) {
        unlockConsole("");
        return;
      }
      const authedUser = sessionStorage.getItem("pwsb_authed_user");
      if (authedUser) {
        unlockConsole(authedUser);
      } else {
        lockConsole();
      }
    } catch (_) {
      lockConsole();
    }
  }

  document.addEventListener("DOMContentLoaded", () => {
    const savedId = localStorage.getItem("pwsb_os_app_id") || DEFAULT_APP_ID;
    const savedKey = localStorage.getItem("pwsb_os_api_key") || "";
    if ($("onesignalAppId")) $("onesignalAppId").value = savedId;
    if ($("onesignalApiKey") && savedKey) $("onesignalApiKey").value = savedKey;

    document.querySelectorAll('input[name="targetScope"]').forEach((r) => {
      r.addEventListener("change", applyScopeUi);
    });
    $("targetStateInput")?.addEventListener("input", applyScopeUi);
    $("targetCityInput")?.addEventListener("input", applyScopeUi);

    $("originCountry")?.addEventListener("change", (e) => {
      const val = e.target.value;
      const mapPreset = {
        "Nepal": ["Kathmandu, Nepal", 27.7172, 85.3240],
        "Afghanistan (Hindu Kush)": ["Hindu Kush, Afghanistan", 36.5000, 70.5000],
        "Myanmar": ["Sagaing, Myanmar", 21.9162, 95.9560],
        "Tibet / China": ["Tibet, China", 29.6500, 91.1000],
        "Pakistan": ["Pakistan", 30.3753, 69.3451],
        "Tajikistan": ["Tajikistan", 38.8610, 71.2761],
        "India (Other State)": ["Uttarkashi, Uttarakhand", 30.7268, 78.4354]
      };
      if (mapPreset[val]) {
        applyOriginPreset(mapPreset[val][0], mapPreset[val][1], mapPreset[val][2], val);
      } else {
        syncOriginDefaultsIfNeeded();
        updateTargetMarker();
      }
    });

    $("originLocation")?.addEventListener("change", (e) => {
      const q = e.target.value.trim();
      const c = state.locations.coords[q.toLowerCase()];
      if (c) {
        state.originLat = c[0];
        state.originLon = c[1];
        updateTargetMarker();
      }
    });

    $("btnMapSetTarget")?.addEventListener("click", () => {
      const raw = ($("mapSearchInput")?.value || "").trim();
      if (!raw) return;
      const stObj = findStateEntry(raw);
      if (stObj) {
        if ($("targetStateInput")) $("targetStateInput").value = stObj.name;
        setSelectedScope("state");
        state.map?.setView([stObj.lat, stObj.lon], 6);
        return;
      }
      const cleanCity = raw.split(",")[0].trim();
      const ctObj = findCityEntry(cleanCity);
      if (ctObj) {
        if ($("targetCityInput")) $("targetCityInput").value = ctObj.city;
        setSelectedScope("city");
        state.map?.setView([ctObj.lat, ctObj.lon], 8);
      }
    });

    $("btnMapSetOrigin")?.addEventListener("click", () => {
      const raw = ($("mapSearchInput")?.value || "").trim();
      if (!raw) return;
      const c = state.locations.coords[raw.toLowerCase()] || state.locations.coords[raw.split(",")[0].trim().toLowerCase()];
      const isForeign = /nepal|afghanistan|myanmar|tibet|china|pakistan|tajikistan/i.test(raw);
      applyOriginPreset(raw, c?.[0], c?.[1], isForeign ? "Nepal" : "India (Other State)");
      if (c) state.map?.setView([c[0], c[1]], 6);
    });

    $("loginForm")?.addEventListener("submit", async (e) => {
      e.preventDefault();
      const username = ($("loginUsername")?.value || "").trim();
      const password = ($("loginPassword")?.value || "").trim();
      setText("loginError", "Verifying...");
      try {
        const res = await fetch("/api/login", {
          method: "POST",
          headers: { "Content-Type": "application/json" },
          body: JSON.stringify({ username, password })
        });
        const data = await res.json();
        if (res.ok && data.ok) {
          sessionStorage.setItem("pwsb_authed_user", username);
          setText("loginError", "");
          unlockConsole(username);
        } else {
          setText("loginError", data.error || "Invalid username or password.");
        }
      } catch (_) {
        setText("loginError", "Server unreachable. Try again.");
      }
    });

    $("btnLogout")?.addEventListener("click", () => {
      sessionStorage.removeItem("pwsb_authed_user");
      if (state.authConfigured) {
        lockConsole();
      }
    });

    $("btnScrollSecurity")?.addEventListener("click", () => {
      $("securitySection")?.scrollIntoView({ behavior: "smooth" });
    });

    $("btnSaveCreds")?.addEventListener("click", async () => {
      const username = ($("secUsername")?.value || "").trim();
      const password = ($("secPassword")?.value || "").trim();
      const confirm = ($("secConfirm")?.value || "").trim();
      if (!username || !password) {
        setText("credStatus", "Enter both username and password.");
        return;
      }
      if (password !== confirm) {
        setText("credStatus", "Passwords do not match.");
        return;
      }
      await fetch("/api/auth", {
        method: "POST",
        headers: { "Content-Type": "application/json" },
        body: JSON.stringify({ username, password })
      });
      state.authConfigured = true;
      sessionStorage.setItem("pwsb_authed_user", username);
      if ($("secPassword")) $("secPassword").value = "";
      if ($("secConfirm")) $("secConfirm").value = "";
      setText("credStatus", "Credentials updated & login gate enabled.");
    });

    $("disasterType")?.addEventListener("change", () => {
      applyEarthquakeDefaultTextIfNeeded(true);
    });
    $("quakeMagnitude")?.addEventListener("input", () => {
      applyEarthquakeDefaultTextIfNeeded(false);
    });

    $("alertSeverity")?.addEventListener("change", (e) => {
      const val = String(e.target.value || "").toLowerCase();
      if ($("fullScreenAlert")) {
        $("fullScreenAlert").checked = (val === "extreme");
      }
    });
    if ($("alertSeverity") && $("fullScreenAlert")) {
      $("fullScreenAlert").checked = ($("alertSeverity").value.toLowerCase() === "extreme");
    }

    $("btnSaveConfig")?.addEventListener("click", saveOneSignalConfig);
    $("alertForm")?.addEventListener("submit", publishManualAlert);
    $("btnPreviewPayload")?.addEventListener("click", () => {
      const el = $("payloadPreview");
      if (!el) return;
      el.classList.toggle("hidden");
      el.textContent = JSON.stringify(buildManualPayload().oneSignalPayload, null, 2);
    });

    $("btnRevokeAll")?.addEventListener("click", () => window.revokeAlert("ALL"));
    $("btnLoadImd")?.addEventListener("click", () => syncImdAlerts(false));
    $("btnSyncImd")?.addEventListener("click", () => syncImdAlerts(true));
    $("btnTestImdOrange")?.addEventListener("click", () => triggerImdLevelTest("orange"));
    $("btnTestImdRed")?.addEventListener("click", () => triggerImdLevelTest("red"));
    $("btnLoadQuakes")?.addEventListener("click", loadEarthquakes);
    $("btnTestUsgsQuake")?.addEventListener("click", triggerUsgsQuakeTest);
    $("btnRefreshMap")?.addEventListener("click", () => {
      syncImdAlerts(false);
      loadEarthquakes();
    });

    $("chkImdAutoPush")?.addEventListener("change", (e) => {
      fetch("/api/imd/auto-push", {
        method: "POST",
        headers: { "Content-Type": "application/json" },
        body: JSON.stringify({ enabled: e.target.checked })
      }).then(() => refreshImdStatus());
    });

    $("btnFetchImdForecast")?.addEventListener("click", async () => {
      const stationId = ($("imdStationId")?.value || "").trim();
      const out = $("imdForecastOutput");
      if (!out) return;
      out.classList.remove("hidden");
      out.textContent = "Fetching IMD station forecast...";
      try {
        const res = await fetch(`/api/imd/city-forecast?id=${encodeURIComponent(stationId)}`);
        out.textContent = JSON.stringify(await res.json(), null, 2);
      } catch (err) {
        out.textContent = String(err);
      }
    });

    document.querySelectorAll(".hist-tab").forEach((btn) => {
      btn.addEventListener("click", () => {
        document.querySelectorAll(".hist-tab").forEach((b) => b.classList.remove("active"));
        btn.classList.add("active");
        state.historyStatusFilter = btn.getAttribute("data-hist-status") || "all";
        renderAlertHistory();
      });
    });
    $("historyCategoryFilter")?.addEventListener("change", (e) => {
      state.historyCategoryFilter = e.target.value || "all";
      renderAlertHistory();
    });
    $("historySearchInput")?.addEventListener("input", (e) => {
      state.historySearchQuery = e.target.value || "";
      renderAlertHistory();
    });
    $("btnRefreshHistory")?.addEventListener("click", loadAlertHistory);
    $("btnExportHistory")?.addEventListener("click", exportHistoryJson);
    $("btnScheduleAlert")?.addEventListener("click", scheduleManualAlert);
    $("btnRefreshScheduled")?.addEventListener("click", loadScheduledAlerts);
    $("btnCancelAllScheduled")?.addEventListener("click", () => window.cancelScheduledAlert("ALL"));

    startAdminClock();
    initAuthGate();
  });
})();
