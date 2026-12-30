package com.happybrown.busarrival

/**
 * 지도 화면(WebView)에 넣는 Leaflet + OpenStreetMap 문서.
 * API 키 없이 동작하고, 라이브러리를 못 불러오면(오프라인·차단) BusEtaBridge.onMapError 로 알린다.
 * 갱신·방향 전환은 페이지를 다시 읽지 않고 window.BusEtaMap.update(...) 로 마커만 바꾼다.
 */
internal object RouteMapHtml {
    const val BASE_URL = "https://buseta.local/"

    val HTML: String = """
<!DOCTYPE html>
<html lang="ko">
<head>
<meta charset="utf-8">
<meta name="viewport" content="width=device-width, initial-scale=1.0, maximum-scale=1.0, user-scalable=no">
<title>BusEta 실시간 노선 지도</title>
<link id="leaflet-css" rel="stylesheet" href="https://unpkg.com/leaflet@1.9.4/dist/leaflet.css"
  onerror="(function(){var l=document.createElement('link');l.rel='stylesheet';l.href='https://cdn.jsdelivr.net/npm/leaflet@1.9.4/dist/leaflet.css';document.head.appendChild(l);})()">
<style>
  html, body { margin: 0; padding: 0; width: 100%; height: 100%; overflow: hidden; background: #EEF3F9; }
  #map { position: absolute; left: 0; top: 0; right: 0; bottom: 0; background: #EEF3F9; }
  .leaflet-control-attribution { font-size: 10px; }
  .leaflet-tooltip.stop-tip {
    font: 700 12px/1.25 -apple-system, Roboto, 'Noto Sans KR', sans-serif;
    color: #0F1A2B; background: #FFFFFF; border: 1px solid #D7E2EE;
    border-radius: 10px; padding: 5px 8px; box-shadow: 0 2px 8px rgba(15, 26, 43, 0.18);
  }
  .leaflet-tooltip.user-tip {
    background: #0A7AFF; color: #FFFFFF; border-color: #0A7AFF; font-weight: 800;
  }
  .bus-icon { background: transparent; border: 0; }
  .bus-pill {
    position: absolute; left: 0; top: 0; display: inline-flex; align-items: center; justify-content: center;
    white-space: nowrap; padding: 4px 9px; border-radius: 999px;
    font: 800 12px/1.15 -apple-system, Roboto, 'Noto Sans KR', sans-serif;
    border: 2px solid #FFFFFF; box-shadow: 0 2px 7px rgba(15, 26, 43, 0.38);
    transform: translate(-50%, -118%);
  }
  .bus-pill::after {
    content: ''; position: absolute; left: 50%; bottom: -6px; margin-left: -5px;
    border-left: 5px solid transparent; border-right: 5px solid transparent; border-top: 6px solid #FFFFFF;
  }
</style>
</head>
<body>
<div id="map"></div>
<script>
(function () {
  var map = null, group = null, state = null, tilesLoaded = false, tilesFailed = 0;

  function bridge(fn, arg) {
    try {
      if (arg === undefined) { BusEtaBridge[fn](); } else { BusEtaBridge[fn](arg); }
    } catch (e) { }
  }

  function loadScript(src, ok, err) {
    var s = document.createElement('script');
    s.src = src; s.async = true; s.onload = ok; s.onerror = err;
    document.head.appendChild(s);
  }

  function fallbackCdn() {
    loadScript('https://cdn.jsdelivr.net/npm/leaflet@1.9.4/dist/leaflet.js',
      function () {
        if (typeof L !== 'undefined') { init(); }
        else { bridge('onMapError', '지도 라이브러리를 불러오지 못했어요'); }
      },
      function () { bridge('onMapError', '지도 라이브러리를 불러오지 못했어요'); });
  }

  function boot() {
    if (typeof L !== 'undefined') { init(); return; }
    loadScript('https://unpkg.com/leaflet@1.9.4/dist/leaflet.js',
      function () { if (typeof L !== 'undefined') { init(); } else { fallbackCdn(); } },
      fallbackCdn);
  }

  function init() {
    if (map) { return; }
    try {
      map = L.map('map', { zoomControl: false, attributionControl: true, preferCanvas: true, minZoom: 5, maxZoom: 19 });
      map.setView([36.6, 127.8], 7);
      var tiles = L.tileLayer('https://tile.openstreetmap.org/{z}/{x}/{y}.png', {
        maxZoom: 19,
        attribution: '&copy; OpenStreetMap contributors'
      });
      tiles.on('tileload', function () {
        tilesLoaded = true; tilesFailed = 0;
        bridge('onMapOk');
      });
      tiles.on('tileerror', function () {
        tilesFailed += 1;
        if (!tilesLoaded && tilesFailed >= 3) {
          bridge('onMapError', '지도 타일을 불러오지 못했어요. 인터넷 연결을 확인해 주세요');
        }
      });
      tiles.addTo(map);
      L.control.zoom({ position: 'topright' }).addTo(map);
      map.on('click', function () { map.closeTooltip(); });
      render(state);
      bridge('onMapReady');
    } catch (e) {
      bridge('onMapError', '지도를 초기화하지 못했어요');
    }
  }

  function clearGroup() {
    if (group) { group.clearLayers(); map.removeLayer(group); group = null; }
  }

  function render(s) {
    state = s;
    if (!map || !s) { return; }
    clearGroup();
    group = L.layerGroup().addTo(map);
    var lineColor = s.color || '#0A7AFF';
    var userColor = s.userColor || '#0A7AFF';
    var stops = s.stops || [];
    var pts = [];
    for (var i = 0; i < stops.length; i++) {
      var st = stops[i];
      var ll = [st.lat, st.lng];
      pts.push(ll);
      var isUser = !!st.target;
      var dot = L.circleMarker(ll, {
        radius: isUser ? 8 : 5,
        color: lineColor,
        weight: isUser ? 3 : 2,
        fillColor: isUser ? userColor : '#FFFFFF',
        fillOpacity: 1
      }).addTo(group);
      dot.bindTooltip((isUser ? '📍 내 정류장 · ' : '') + st.name, {
        permanent: isUser, direction: 'top', offset: [0, isUser ? -12 : -6]
      });
    }
    if (pts.length >= 2) {
      L.polyline(pts, {
        color: lineColor, weight: 5, opacity: 0.85, lineJoin: 'round', lineCap: 'round'
      }).addTo(group);
    } else if (pts.length === 1) {
      L.circleMarker(pts[0], { radius: 6, color: lineColor, weight: 2, fillOpacity: 0 }).addTo(group);
    }
    var buses = s.buses || [];
    for (var j = 0; j < buses.length; j++) {
      var b = buses[j];
      var label = b.label ? ('🚌 ' + b.label) : '🚌';
      var html = '<div class="bus-pill" style="background:' + (b.bg || '#0A7AFF') +
        ';color:' + (b.fg || '#FFFFFF') + '">' + label + '</div>';
      var icon = L.divIcon({ className: 'bus-icon', html: html, iconSize: [0, 0], iconAnchor: [0, 0] });
      var bm = L.marker([b.lat, b.lng], { icon: icon, keyboard: false }).addTo(group);
      bm.bindTooltip(b.label ? ('이 버스 · 빈자리 ' + b.label) : '이 버스 · 좌석 정보 없음', {
        direction: 'bottom', offset: [0, 2]
      });
    }
  }

  window.BusEtaMap = {
    update: function (s) {
      if (!s) { return; }
      state = s;
      if (map) { render(s); }
    },
    centerOnUser: function () {
      if (!map || !state || !state.user) { return false; }
      var z = Math.max(map.getZoom() || 0, 15);
      map.setView([state.user.lat, state.user.lng], z, { animate: true });
      return true;
    },
    fitRoute: function () {
      if (!map || !state) { return false; }
      var stops = state.stops || [];
      var pts = [];
      for (var i = 0; i < stops.length; i++) { pts.push([stops[i].lat, stops[i].lng]); }
      if (pts.length === 0 && state.user) { pts.push([state.user.lat, state.user.lng]); }
      if (pts.length === 0) { return false; }
      if (pts.length === 1) { map.setView(pts[0], 15, { animate: true }); return true; }
      map.fitBounds(L.latLngBounds(pts), { padding: [42, 42], maxZoom: 16 });
      return true;
    }
  };

  boot();
  window.setTimeout(function () {
    if (!map) { bridge('onMapError', '지도를 불러오는 데 시간이 오래 걸려요. 인터넷 연결을 확인해 주세요'); }
  }, 10000);
})();
</script>
</body>
</html>
""".trimIndent()
}
