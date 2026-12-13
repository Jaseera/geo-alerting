import { useEffect, useRef } from 'react';
import maplibregl, { type GeoJSONSource, type StyleSpecification } from 'maplibre-gl';
import 'maplibre-gl/dist/maplibre-gl.css';
import { alerts, assets, assetsDirty, clearAssetsDirty, getVersion } from './store';
import type { TrackPoint, ZoneDto } from './types';

/** The site straddles the 180 degree meridian: display longitudes in 0..360 so nothing jumps
 *  across the map. Data keeps -180..180; this is a rendering concern only. */
const dispLon = (lon: number): number => (lon < 0 ? lon + 360 : lon);

/** Palette shared by the map layers and the legend (styles.css uses the same values). */
const C = {
  restricted: '#ff5a64',
  advisory: '#f5b84a',
  surface: '#cfe3f7',
  air: '#9db4ff',
  alerted: '#ff5a64',
  selected: '#facc15',
  track: '#38bdf8',
  halo: '#08111f',
};

// No basemap, no glyphs, no sprites: nothing is fetched from any host. Labels are DOM markers.
// No background layer: the canvas is transparent and the CSS gradient of .map shows through.
const STYLE: StyleSpecification = { version: 8, sources: {}, layers: [] };

/** 1 degree minor lines and 5 degree major lines over the operating area. */
function graticule(): GeoJSON.FeatureCollection {
  const f: GeoJSON.Feature[] = [];
  for (let lon = 150; lon <= 200; lon += 1) f.push({ type: 'Feature', properties: { major: lon % 5 === 0 }, geometry: { type: 'LineString', coordinates: [[lon, 15], [lon, 55]] } });
  for (let lat = 15; lat <= 55; lat += 1) f.push({ type: 'Feature', properties: { major: lat % 5 === 0 }, geometry: { type: 'LineString', coordinates: [[150, lat], [200, lat]] } });
  return { type: 'FeatureCollection', features: f };
}

/** Heading chevron, drawn at 2x for crisp edges. SDF so colour and halo are set by the layer. */
function arrowImage(): ImageData {
  const s = 64; const c = document.createElement('canvas'); c.width = s; c.height = s;
  const g = c.getContext('2d')!;
  g.fillStyle = '#fff'; g.beginPath();
  g.moveTo(32, 6); g.lineTo(52, 54); g.lineTo(32, 43); g.lineTo(12, 54); g.closePath(); g.fill();
  return g.getImageData(0, 0, s, s);
}

const empty = (): GeoJSON.FeatureCollection => ({ type: 'FeatureCollection', features: [] });

interface Props { zones: ZoneDto[]; selected: string | null; track: TrackPoint[]; onSelect: (id: string) => void }

export function MapView({ zones, selected, track, onSelect }: Props): JSX.Element {
  const el = useRef<HTMLDivElement>(null);
  const mapRef = useRef<maplibregl.Map | null>(null);
  const countRef = useRef<HTMLSpanElement>(null);
  const onSelectRef = useRef(onSelect);
  onSelectRef.current = onSelect;

  useEffect(() => {
    const map = new maplibregl.Map({ container: el.current!, style: STYLE, center: [172, 36.5], zoom: 5, attributionControl: false, pixelRatio: Math.max(1, window.devicePixelRatio) });
    mapRef.current = map;
    map.addControl(new maplibregl.NavigationControl({ showCompass: false }), 'top-right');
    map.addControl(new maplibregl.ScaleControl({ unit: 'nautical' }), 'bottom-right');
    map.on('load', () => {
      map.addImage('arrow', arrowImage(), { sdf: true, pixelRatio: 2 });

      map.addSource('grid', { type: 'geojson', data: graticule() });
      map.addLayer({ id: 'grid-minor', type: 'line', source: 'grid', filter: ['!=', ['get', 'major'], true], paint: { 'line-color': '#1b2b42', 'line-width': 0.6, 'line-opacity': ['interpolate', ['linear'], ['zoom'], 4, 0, 6, 0.8] } });
      map.addLayer({ id: 'grid-major', type: 'line', source: 'grid', filter: ['==', ['get', 'major'], true], paint: { 'line-color': '#26405f', 'line-width': 1 } });

      // Zones: soft fill, a blurred glow under a crisp outline. Class is shown by colour AND line
      // style (solid vs dashed), not colour alone. MapLibre has no data-driven dasharray, hence
      // separate filtered layers per class.
      map.addSource('zones', { type: 'geojson', data: empty() });
      const restricted: maplibregl.FilterSpecification = ['==', ['get', 'cls'], 'RESTRICTED'];
      const advisory: maplibregl.FilterSpecification = ['!=', ['get', 'cls'], 'RESTRICTED'];
      map.addLayer({ id: 'zones-fill', type: 'fill', source: 'zones', paint: { 'fill-color': ['match', ['get', 'cls'], 'RESTRICTED', C.restricted, C.advisory], 'fill-opacity': ['match', ['get', 'cls'], 'RESTRICTED', 0.14, 0.08] } });
      map.addLayer({ id: 'zones-glow', type: 'line', source: 'zones', filter: restricted, paint: { 'line-color': C.restricted, 'line-width': 8, 'line-blur': 6, 'line-opacity': 0.35 } });
      map.addLayer({ id: 'zones-line-restricted', type: 'line', source: 'zones', filter: restricted, layout: { 'line-join': 'round' }, paint: { 'line-color': C.restricted, 'line-width': 1.8 } });
      map.addLayer({ id: 'zones-line-advisory', type: 'line', source: 'zones', filter: advisory, layout: { 'line-join': 'round' }, paint: { 'line-color': C.advisory, 'line-width': 1.5, 'line-dasharray': [3, 2] } });

      // Track of the selected asset: fades in from its oldest point (line-gradient needs lineMetrics).
      map.addSource('track', { type: 'geojson', data: empty(), lineMetrics: true });
      map.addLayer({
        id: 'track', type: 'line', source: 'track', layout: { 'line-cap': 'round', 'line-join': 'round' },
        paint: { 'line-width': 3, 'line-gradient': ['interpolate', ['linear'], ['line-progress'], 0, 'rgba(56,189,248,0)', 1, C.track] },
      });

      map.addSource('assets', { type: 'geojson', data: empty() });
      // Ring behind assets that have an OPEN or CLAIMED alert, and behind the selected asset.
      map.addLayer({
        id: 'assets-ring', type: 'circle', source: 'assets', filter: ['any', ['==', ['get', 'al'], true], ['==', ['get', 'sel'], true]],
        paint: {
          'circle-radius': ['interpolate', ['linear'], ['zoom'], 4, 6, 9, 13],
          'circle-color': ['case', ['==', ['get', 'sel'], true], C.selected, C.alerted],
          'circle-opacity': 0.18,
          'circle-stroke-width': 1.5,
          'circle-stroke-color': ['case', ['==', ['get', 'sel'], true], C.selected, C.alerted],
          'circle-stroke-opacity': 0.9,
        },
      });
      const color: maplibregl.ExpressionSpecification = ['case', ['==', ['get', 'sel'], true], C.selected, ['==', ['get', 'al'], true], C.alerted, ['==', ['get', 'k'], 'AIR'], C.air, C.surface];
      map.addLayer({
        id: 'assets-dot', type: 'circle', source: 'assets', filter: ['!', ['has', 'h']],
        paint: { 'circle-radius': ['interpolate', ['linear'], ['zoom'], 4, 2, 9, 4], 'circle-color': color, 'circle-stroke-color': C.halo, 'circle-stroke-width': 1 },
      });
      map.addLayer({
        id: 'assets', type: 'symbol', source: 'assets', filter: ['has', 'h'],
        layout: {
          'icon-image': 'arrow', 'icon-size': ['interpolate', ['linear'], ['zoom'], 4, 0.28, 9, 0.6, 12, 0.8],
          'icon-rotate': ['get', 'h'], 'icon-rotation-alignment': 'map', 'icon-allow-overlap': true, 'icon-ignore-placement': true,
          'symbol-sort-key': ['case', ['==', ['get', 'sel'], true], 2, ['==', ['get', 'al'], true], 1, 0],
        },
        paint: { 'icon-color': color, 'icon-halo-color': C.halo, 'icon-halo-width': 1.2 },
      });

      const pick = (e: maplibregl.MapLayerMouseEvent): void => { const id = e.features?.[0]?.properties?.['id']; if (typeof id === 'string') onSelectRef.current(id); };
      for (const layer of ['assets', 'assets-dot']) {
        map.on('click', layer, pick);
        map.on('mouseenter', layer, () => { map.getCanvas().style.cursor = 'pointer'; });
        map.on('mouseleave', layer, () => { map.getCanvas().style.cursor = ''; });
      }
    });
    return () => map.remove();
  }, []);

  // Zones + DOM labels (no glyph server needed).
  useEffect(() => {
    const map = mapRef.current; if (!map || zones.length === 0) return;
    const markers: maplibregl.Marker[] = [];
    const apply = (): void => {
      const features: GeoJSON.Feature[] = zones.map((z) => ({
        type: 'Feature', properties: { id: z.zoneId, cls: z.zoneClass },
        geometry: { type: 'MultiPolygon', coordinates: z.polygons.map((p) => p.map((r) => r.map(([lo, la]) => [dispLon(lo!), la!]))) },
      }));
      (map.getSource('zones') as GeoJSONSource).setData({ type: 'FeatureCollection', features });
      for (const z of zones) {
        const ring = z.polygons[0]![0]!;
        const lon = ring.reduce((s, p) => s + dispLon(p[0]!), 0) / ring.length; const lat = ring.reduce((s, p) => s + p[1]!, 0) / ring.length;
        const d = document.createElement('div'); d.className = `zone-label ${z.zoneClass.toLowerCase()}`; d.setAttribute('aria-hidden', 'true');
        const id = document.createElement('span'); id.className = 'zone-id'; id.textContent = z.zoneId;
        d.append(id, document.createTextNode(` ${z.name}`));
        d.title = `${z.zoneId} ${z.name} · ${z.zoneClass}`;
        markers.push(new maplibregl.Marker({ element: d }).setLngLat([lon, lat]).addTo(map));
      }
    };
    // The 'zones' source exists once the load handler has run. Do not test isStyleLoaded(): it is
    // briefly false while any GeoJSON source is still parsing, and 'load' never fires a second time,
    // so zones arriving in that window were never drawn.
    if (map.getSource('zones')) apply(); else map.once('load', apply);
    return () => { map.off('load', apply); markers.forEach((m) => m.remove()); };
  }, [zones]);

  // Asset layer: rebuilt at most twice a second, only when something changed (positions, alerts or
  // the selection). Tiling happens in MapLibre's worker; the main thread only builds 3,000 small objects.
  const selRef = useRef(selected); selRef.current = selected;
  useEffect(() => {
    let lastSel: string | null = null;
    let lastAlerts = -1;
    const t = setInterval(() => {
      const map = mapRef.current; const src = map?.getSource('assets') as GeoJSONSource | undefined;
      const alertVersion = getVersion();
      if (!src || (!assetsDirty && lastSel === selRef.current && lastAlerts === alertVersion)) return;
      clearAssetsDirty(); lastSel = selRef.current; lastAlerts = alertVersion;
      const alerted = new Set<string>();
      for (const a of alerts.values()) if (a.status !== 'RESOLVED') alerted.add(a.assetId);
      const features: GeoJSON.Feature[] = [];
      for (const a of assets.values()) {
        const props: Record<string, unknown> = { id: a.id, k: a.kind, sel: a.id === lastSel, al: alerted.has(a.id) };
        if (a.h !== null) props['h'] = a.h;
        features.push({ type: 'Feature', properties: props, geometry: { type: 'Point', coordinates: [dispLon(a.lon), a.lat] } });
      }
      src.setData({ type: 'FeatureCollection', features });
      if (countRef.current) countRef.current.textContent = `${assets.size.toLocaleString()} assets · ${alerted.size} in alert`;
    }, 500);
    return () => clearInterval(t);
  }, []);

  useEffect(() => {
    const src = mapRef.current?.getSource('track') as GeoJSONSource | undefined; if (!src) return;
    src.setData(track.length < 2 ? empty() : { type: 'FeatureCollection', features: [{ type: 'Feature', properties: {}, geometry: { type: 'LineString', coordinates: track.map((p) => [dispLon(p.lon), p.lat]) } }] });
  }, [track]);

  return (
    <div className="map-wrap">
      <div ref={el} className="map" role="region" aria-label="Map of assets and zones. Use the Zone occupancy tab for a text view." />
      <div className="map-legend" aria-label="Map legend">
        <span ref={countRef} className="legend-count" />
        <ul>
          <li><i className="sw zone restricted" />Restricted zone</li>
          <li><i className="sw zone advisory" />Advisory zone</li>
          <li><i className="sw arrow surface" />Surface asset</li>
          <li><i className="sw arrow air" />Air asset</li>
          <li><i className="sw ring alerted" />Active alert</li>
          <li><i className="sw ring selected" />Selected</li>
        </ul>
      </div>
    </div>
  );
}
