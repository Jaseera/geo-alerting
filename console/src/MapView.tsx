import { useEffect, useRef } from 'react';
import maplibregl, { type GeoJSONSource, type StyleSpecification } from 'maplibre-gl';
import 'maplibre-gl/dist/maplibre-gl.css';
import { alerts, assets, assetsDirty, clearAssetsDirty, getVersion } from './store';
import type { TrackPoint, ZoneDto } from './types';

/** The site straddles the 180 degree meridian: display longitudes in 0..360 so nothing jumps
 *  across the map. Data keeps -180..180; this is a rendering concern only. */
const dispLon = (lon: number): number => (lon < 0 ? lon + 360 : lon);

/** Display longitude (any range) as a chart label: 172°E, 180°, 178°W. */
function fmtLon(lon: number, digits = 0): string {
  let l = ((lon + 180) % 360 + 360) % 360 - 180;   // -180..180
  if (Math.abs(Math.abs(l) - 180) < 1e-9) return '180°';
  const hemi = l < 0 ? 'W' : 'E'; l = Math.abs(l);
  return `${l.toFixed(digits)}°${l === 0 ? '' : hemi}`;
}
const fmtLat = (lat: number, digits = 0): string => `${Math.abs(lat).toFixed(digits)}°${lat < 0 ? 'S' : lat > 0 ? 'N' : ''}`;

/** Palette shared by the map layers and the legend (styles.css uses the same values). */
const C = {
  restricted: '#d92d20',
  advisory: '#d97706',
  surface: '#1e3a5f',
  air: '#7c3aed',
  alerted: '#d92d20',
  selected: '#f59e0b',
  track: '#0369a1',
  halo: '#ffffff',
};

/** Operating area in display longitudes (0..360): every zone and ~99% of positions lie inside it. */
const HOME: maplibregl.LngLatBoundsLike = [[166, 30], [183, 42]];
/** Panning stops here: a margin around HOME so edge assets can still be centred, never open ocean. */
const LIMIT: maplibregl.LngLatBoundsLike = [[158, 24], [191, 48]];
const MIN_ZOOM = 3.5;
const MAX_ZOOM = 13;
/** Room for the floating cards: summary (top left), legend (bottom left), zoom buttons (top right). */
const FIT_PADDING = { top: 90, bottom: 110, left: 70, right: 70 };
/** Below this zoom, zone labels show only their id (names overlap when zoomed out). */
const LABEL_NAME_ZOOM = 5.5;
/** From this zoom on, assets with a heading are drawn as arrows; below it every asset is a dot. */
const ARROW_ZOOM = 6.5;

/** "Fit operating area" button, styled like the zoom buttons. View only: no data changes. */
class HomeControl implements maplibregl.IControl {
  private box: HTMLDivElement | null = null;
  constructor(private readonly onHome?: () => void) {}
  onAdd(map: maplibregl.Map): HTMLElement {
    const box = document.createElement('div'); box.className = 'maplibregl-ctrl maplibregl-ctrl-group';
    const b = document.createElement('button'); b.type = 'button'; b.className = 'ctrl-home';
    b.title = 'Fit operating area'; b.setAttribute('aria-label', 'Fit map to operating area');
    b.innerHTML = '<svg viewBox="0 0 20 20" width="18" height="18" aria-hidden="true"><path d="M3 7V3h4M13 3h4v4M17 13v4h-4M7 17H3v-4" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round"/><circle cx="10" cy="10" r="2.2" fill="currentColor"/></svg>';
    b.addEventListener('click', () => { this.onHome?.(); map.fitBounds(HOME, { padding: FIT_PADDING, duration: 600 }); });
    box.append(b); this.box = box; return box;
  }
  onRemove(): void { this.box?.remove(); this.box = null; }
}

// No basemap, no glyphs, no sprites: nothing is fetched from any host. Labels are DOM elements.
// No background layer: the canvas is transparent and the CSS "ocean" of .map shows through.
const STYLE: StyleSpecification = { version: 8, sources: {}, layers: [] };

/** 1 degree minor lines, 5 degree major lines and the 180 degree date line over the operating area. */
function graticule(): GeoJSON.FeatureCollection {
  const f: GeoJSON.Feature[] = [];
  const line = (kind: string, coordinates: number[][]): GeoJSON.Feature => ({ type: 'Feature', properties: { kind }, geometry: { type: 'LineString', coordinates } });
  for (let lon = 155; lon <= 195; lon += 1) f.push(line(lon === 180 ? 'dateline' : lon % 5 === 0 ? 'major' : 'minor', [[lon, 20], [lon, 52]]));
  for (let lat = 20; lat <= 52; lat += 1) f.push(line(lat % 5 === 0 ? 'major' : 'minor', [[155, lat], [195, lat]]));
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

/** Diagonal hatch for zone fills, as on nautical and aeronautical charts. Drawn locally, nothing fetched. */
function hatchImage(color: string, alpha: number): ImageData {
  const s = 16; const c = document.createElement('canvas'); c.width = s; c.height = s;
  const g = c.getContext('2d')!;
  g.strokeStyle = color; g.globalAlpha = alpha; g.lineWidth = 2.2; g.lineCap = 'square';
  g.beginPath(); g.moveTo(-4, s + 4); g.lineTo(s + 4, -4); g.moveTo(-4, 4); g.lineTo(4, -4); g.moveTo(s - 4, s + 4); g.lineTo(s + 4, s - 4); g.stroke();
  return g.getImageData(0, 0, s, s);
}

type Bounds = [[number, number], [number, number]];
/** Bounding box of a zone in display longitudes (all parts, all rings). */
function zoneBounds(z: ZoneDto): Bounds {
  let w = Infinity; let s = Infinity; let e = -Infinity; let n = -Infinity;
  for (const poly of z.polygons) for (const ring of poly) for (const [lo, la] of ring) {
    const x = dispLon(lo!); w = Math.min(w, x); e = Math.max(e, x); s = Math.min(s, la!); n = Math.max(n, la!);
  }
  return [[w, s], [e, n]];
}
/** Zoom cap when fitting a zone: the smallest zone (Z-11, ~3 km) would otherwise fill the screen. */
const ZONE_MAX_ZOOM = 10.5;
const ASSET_LAYERS = ['assets', 'assets-dot', 'assets-dot-far'];

const empty = (): GeoJSON.FeatureCollection => ({ type: 'FeatureCollection', features: [] });

interface Props { zones: ZoneDto[]; selected: string | null; track: TrackPoint[]; onSelect: (id: string) => void }

export function MapView({ zones, selected, track, onSelect }: Props): JSX.Element {
  const el = useRef<HTMLDivElement>(null);
  const mapRef = useRef<maplibregl.Map | null>(null);
  const countRef = useRef<HTMLSpanElement>(null);
  const alertCountRef = useRef<HTMLSpanElement>(null);
  const gridLabelsRef = useRef<HTMLDivElement>(null);
  const cursorRef = useRef<HTMLDivElement>(null);
  const onSelectRef = useRef(onSelect);
  onSelectRef.current = onSelect;
  /** Zone id -> bounds, filled when zones arrive; used by zone clicks (map and tags). */
  const zoneBoundsRef = useRef(new Map<string, Bounds>());
  /** Zone currently highlighted after a click (view state only). */
  const activeZoneRef = useRef<string | null>(null);
  const setActiveZone = (map: maplibregl.Map, id: string | null): void => {
    const prev = activeZoneRef.current;
    if (prev && map.getSource('zones')) map.setFeatureState({ source: 'zones', id: prev }, { active: false });
    activeZoneRef.current = id;
    if (id && map.getSource('zones')) map.setFeatureState({ source: 'zones', id }, { active: true });
    el.current?.querySelectorAll('.zone-label').forEach((n) => n.classList.toggle('active', (n as HTMLElement).dataset['zone'] === id));
  };
  /** Click on a zone: fly to fit it and highlight it. */
  const zoomToZoneRef = useRef<(id: string) => void>(() => {});
  zoomToZoneRef.current = (id: string): void => {
    const map = mapRef.current; const b = zoneBoundsRef.current.get(id); if (!map || !b) return;
    setActiveZone(map, id);
    // Extra margin so the surroundings (neighbouring zones, approaching assets) stay in view.
    map.fitBounds(b, { padding: { top: 150, bottom: 170, left: 180, right: 180 }, maxZoom: ZONE_MAX_ZOOM, duration: 800 });
  };

  useEffect(() => {
    // North-up, flat, framed on the operating area. Zoom in/out freely between MIN_ZOOM and MAX_ZOOM;
    // panning is held inside LIMIT (MapLibre also raises the minimum zoom so LIMIT fills the view).
    // World copies stay on: the area crosses 180 degrees, and east of it is the next world copy.
    const map = new maplibregl.Map({
      container: el.current!, style: STYLE, bounds: HOME, fitBoundsOptions: { padding: FIT_PADDING },
      maxBounds: LIMIT, minZoom: MIN_ZOOM, maxZoom: MAX_ZOOM,
      dragRotate: false, pitchWithRotate: false, touchPitch: false,
      attributionControl: false, pixelRatio: Math.max(1, window.devicePixelRatio),
    });
    map.touchZoomRotate.disableRotation();
    map.keyboard.disableRotation();
    mapRef.current = map;
    map.addControl(new maplibregl.NavigationControl({ showCompass: false }), 'top-right');
    map.addControl(new HomeControl(() => setActiveZone(map, null)), 'top-right');
    map.addControl(new maplibregl.ScaleControl({ unit: 'nautical', maxWidth: 120 }), 'bottom-right');

    // Degree labels along the top and left edges, like a chart's neatline. Redrawn once per frame at most.
    let frame = 0;
    const drawGrid = (): void => {
      frame = 0;
      const box = gridLabelsRef.current; if (!box) return;
      el.current?.classList.toggle('labels-compact', map.getZoom() < LABEL_NAME_ZOOM);
      const b = map.getBounds(); const step = map.getZoom() < LABEL_NAME_ZOOM ? 5 : 1;
      const w = box.clientWidth; const h = box.clientHeight; const c = map.getCenter();
      const html: string[] = [];
      for (let lon = Math.ceil(b.getWest() / step) * step; lon <= b.getEast(); lon += step) {
        const x = map.project([lon, c.lat]).x; if (x < 40 || x > w - 70) continue;
        html.push(`<span class="gl gl-x${lon === 180 ? ' gl-date' : ''}" style="left:${x.toFixed(1)}px">${fmtLon(lon)}</span>`);
      }
      for (let lat = Math.ceil(b.getSouth() / step) * step; lat <= b.getNorth(); lat += step) {
        const y = map.project([c.lng, lat]).y; if (y < 30 || y > h - 20) continue;
        html.push(`<span class="gl gl-y" style="top:${y.toFixed(1)}px">${fmtLat(lat)}</span>`);
      }
      box.innerHTML = html.join('');
    };
    const scheduleGrid = (): void => { if (!frame) frame = requestAnimationFrame(drawGrid); };
    map.on('move', scheduleGrid); map.on('resize', scheduleGrid);

    // Cursor position readout (display only).
    map.on('mousemove', (e) => { if (cursorRef.current) cursorRef.current.textContent = `${fmtLat(e.lngLat.lat, 3)}  ${fmtLon(e.lngLat.lng, 3)}`; });
    map.getCanvas().addEventListener('mouseleave', () => { if (cursorRef.current) cursorRef.current.textContent = ''; });

    map.on('load', () => {
      scheduleGrid();
      map.addImage('arrow', arrowImage(), { sdf: true, pixelRatio: 2 });
      map.addImage('hatch-restricted', hatchImage(C.restricted, 0.55), { pixelRatio: 2 });
      map.addImage('hatch-advisory', hatchImage(C.advisory, 0.5), { pixelRatio: 2 });

      map.addSource('grid', { type: 'geojson', data: graticule() });
      map.addLayer({ id: 'grid-minor', type: 'line', source: 'grid', filter: ['==', ['get', 'kind'], 'minor'], paint: { 'line-color': '#ffffff', 'line-width': 0.6, 'line-opacity': ['interpolate', ['linear'], ['zoom'], 4.5, 0, 6, 0.45] } });
      map.addLayer({ id: 'grid-major', type: 'line', source: 'grid', filter: ['==', ['get', 'kind'], 'major'], paint: { 'line-color': '#ffffff', 'line-width': 1, 'line-opacity': 0.75 } });
      map.addLayer({ id: 'grid-dateline', type: 'line', source: 'grid', filter: ['==', ['get', 'kind'], 'dateline'], paint: { 'line-color': '#5b7c9c', 'line-width': 1.2, 'line-dasharray': [6, 4], 'line-opacity': 0.8 } });

      // Zones: soft fill under the assets; outlines are added after the asset layers (below).
      map.addSource('zones', { type: 'geojson', data: empty(), promoteId: 'id' });
      const restricted: maplibregl.FilterSpecification = ['==', ['get', 'cls'], 'RESTRICTED'];
      const advisory: maplibregl.FilterSpecification = ['!=', ['get', 'cls'], 'RESTRICTED'];
      map.addLayer({ id: 'zones-fill', type: 'fill', source: 'zones', paint: { 'fill-color': '#ffffff', 'fill-opacity': 0.55 } });
      map.addLayer({ id: 'zones-hatch', type: 'fill', source: 'zones', paint: { 'fill-pattern': ['match', ['get', 'cls'], 'RESTRICTED', 'hatch-restricted', 'hatch-advisory'] } });

      // Track of the selected asset: fades in from its oldest point (line-gradient needs lineMetrics).
      map.addSource('track', { type: 'geojson', data: empty(), lineMetrics: true });
      map.addLayer({ id: 'track-casing', type: 'line', source: 'track', layout: { 'line-cap': 'round', 'line-join': 'round' }, paint: { 'line-color': '#ffffff', 'line-width': 6, 'line-opacity': 0.8 } });
      map.addLayer({
        id: 'track', type: 'line', source: 'track', layout: { 'line-cap': 'round', 'line-join': 'round' },
        paint: { 'line-width': 3, 'line-gradient': ['interpolate', ['linear'], ['line-progress'], 0, 'rgba(3,105,161,0.15)', 1, C.track] },
      });

      map.addSource('assets', { type: 'geojson', data: empty() });
      // Ring behind assets that have an OPEN or CLAIMED alert, and behind the selected asset.
      map.addLayer({
        id: 'assets-ring', type: 'circle', source: 'assets', filter: ['any', ['==', ['get', 'al'], true], ['==', ['get', 'sel'], true]],
        paint: {
          // 'zoom' must be the input of a top-level interpolate: the selected/alerted choice goes inside each stop.
          'circle-radius': ['interpolate', ['linear'], ['zoom'], 4, ['case', ['==', ['get', 'sel'], true], 8, 3.5], 6, ['case', ['==', ['get', 'sel'], true], 10, 5], 9, ['case', ['==', ['get', 'sel'], true], 16, 12]],
          'circle-color': ['case', ['==', ['get', 'sel'], true], C.selected, C.alerted],
          'circle-opacity': 0.22,
          'circle-stroke-width': ['case', ['==', ['get', 'sel'], true], 2.5, 1.6],
          'circle-stroke-color': ['case', ['==', ['get', 'sel'], true], C.selected, C.alerted],
          'circle-stroke-opacity': 0.9,
        },
      });
      const color: maplibregl.ExpressionSpecification = ['case', ['==', ['get', 'sel'], true], C.selected, ['==', ['get', 'al'], true], C.alerted, ['==', ['get', 'k'], 'AIR'], C.air, C.surface];
      // Zoomed out: every asset is a small dot (3,000 arrows at this scale are noise).
      map.addLayer({
        id: 'assets-dot-far', type: 'circle', source: 'assets', maxzoom: ARROW_ZOOM,
        paint: { 'circle-radius': ['interpolate', ['linear'], ['zoom'], 4, 1.6, ARROW_ZOOM, 2.6], 'circle-color': color, 'circle-opacity': 0.85, 'circle-stroke-color': C.halo, 'circle-stroke-width': 0.6 },
      });
      // Zoomed in: dots only for assets without a heading, arrows for the rest.
      map.addLayer({
        id: 'assets-dot', type: 'circle', source: 'assets', minzoom: ARROW_ZOOM, filter: ['!', ['has', 'h']],
        paint: { 'circle-radius': ['interpolate', ['linear'], ['zoom'], ARROW_ZOOM, 2.8, 10, 5], 'circle-color': color, 'circle-stroke-color': C.halo, 'circle-stroke-width': 1 },
      });
      map.addLayer({
        id: 'assets', type: 'symbol', source: 'assets', minzoom: ARROW_ZOOM, filter: ['has', 'h'],
        layout: {
          'icon-image': 'arrow', 'icon-size': ['interpolate', ['linear'], ['zoom'], ARROW_ZOOM, 0.34, 9, 0.6, 12, 0.8],
          'icon-rotate': ['get', 'h'], 'icon-rotation-alignment': 'map', 'icon-allow-overlap': true, 'icon-ignore-placement': true,
          'symbol-sort-key': ['case', ['==', ['get', 'sel'], true], 2, ['==', ['get', 'al'], true], 1, 0],
        },
        paint: { 'icon-color': color, 'icon-halo-color': C.halo, 'icon-halo-width': 1 },
      });

      // Zone outlines above the assets so a dense area never hides a boundary. Class is shown by colour
      // AND line style (solid vs dashed). MapLibre has no data-driven dasharray, hence one layer per class.
      map.addLayer({ id: 'zones-casing', type: 'line', source: 'zones', layout: { 'line-join': 'round' }, paint: { 'line-color': '#ffffff', 'line-width': 4.5, 'line-opacity': 0.85 } });
      map.addLayer({ id: 'zones-line-restricted', type: 'line', source: 'zones', filter: restricted, layout: { 'line-join': 'round' }, paint: { 'line-color': C.restricted, 'line-width': 2 } });
      map.addLayer({ id: 'zones-line-advisory', type: 'line', source: 'zones', filter: advisory, layout: { 'line-join': 'round' }, paint: { 'line-color': C.advisory, 'line-width': 2, 'line-dasharray': [3, 2] } });
      // Hover / clicked-zone highlight: a wider outline in the zone's colour (feature-state, no data change).
      map.addLayer({
        id: 'zones-highlight', type: 'line', source: 'zones', layout: { 'line-join': 'round' },
        paint: {
          'line-color': ['match', ['get', 'cls'], 'RESTRICTED', C.restricted, C.advisory],
          'line-width': ['case', ['boolean', ['feature-state', 'active'], false], 4, ['boolean', ['feature-state', 'hover'], false], 3.5, 0],
          'line-opacity': ['case', ['boolean', ['feature-state', 'active'], false], 1, 0.7],
        },
      });

      const pick = (e: maplibregl.MapLayerMouseEvent): void => { const id = e.features?.[0]?.properties?.['id']; if (typeof id === 'string') onSelectRef.current(id); };
      for (const layer of ASSET_LAYERS) map.on('click', layer, pick);

      // Zone click: zoom to the zone, unless the click was on an asset (asset selection wins).
      // A click on open water clears the zone highlight.
      const layersPresent = (ids: string[]): string[] => ids.filter((id) => map.getLayer(id));
      map.on('click', (e) => {
        if (map.queryRenderedFeatures(e.point, { layers: layersPresent(ASSET_LAYERS) }).length) return;
        const z = map.queryRenderedFeatures(e.point, { layers: ['zones-fill'] })[0];
        const id = z?.properties?.['id'];
        if (typeof id === 'string') zoomToZoneRef.current(id); else setActiveZone(map, null);
      });
      // Hover: pointer over assets and zones, outline on the hovered zone.
      let hovered: string | null = null;
      const setHover = (id: string | null): void => {
        if (hovered === id) return;
        if (hovered) map.setFeatureState({ source: 'zones', id: hovered }, { hover: false });
        hovered = id;
        if (id) map.setFeatureState({ source: 'zones', id }, { hover: true });
      };
      map.on('mousemove', (e) => {
        const onAsset = map.queryRenderedFeatures(e.point, { layers: layersPresent(ASSET_LAYERS) }).length > 0;
        const z = onAsset ? undefined : map.queryRenderedFeatures(e.point, { layers: ['zones-fill'] })[0];
        const id = z?.properties?.['id'];
        setHover(typeof id === 'string' ? id : null);
        map.getCanvas().style.cursor = onAsset || typeof id === 'string' ? 'pointer' : '';
      });
      map.getCanvas().addEventListener('mouseleave', () => setHover(null));
    });
    return () => { if (frame) cancelAnimationFrame(frame); map.remove(); };
  }, []);

  // Zones + DOM labels (no glyph server needed). Each tag sits just above its zone so it never hides it.
  useEffect(() => {
    const map = mapRef.current; if (!map || zones.length === 0) return;
    type Tag = { marker: maplibregl.Marker; el: HTMLElement; lon: number; top: number; bottom: number };
    const tags: Tag[] = [];
    // Tags sit above their zone; where two would overlap (Z-04 / Z-05), the later one moves below its zone.
    const layout = (): void => {
      el.current?.classList.toggle('labels-compact', map.getZoom() < LABEL_NAME_ZOOM);
      for (const t of tags) { t.marker.setLngLat([t.lon, t.top]).setOffset([0, -4]); t.el.classList.remove('below'); }
      const placed: DOMRect[] = [];
      const hits = (r: DOMRect): boolean => placed.some((p) => r.left < p.right + 2 && r.right > p.left - 2 && r.top < p.bottom + 2 && r.bottom > p.top - 2);
      for (const t of tags) {
        let r = t.el.getBoundingClientRect();
        if (hits(r)) { t.marker.setLngLat([t.lon, t.bottom]).setOffset([0, r.height + 4]); t.el.classList.add('below'); r = t.el.getBoundingClientRect(); }
        placed.push(r);
      }
    };
    const apply = (): void => {
      zoneBoundsRef.current = new Map(zones.map((z) => [z.zoneId, zoneBounds(z)]));
      const features: GeoJSON.Feature[] = zones.map((z) => ({
        type: 'Feature', properties: { id: z.zoneId, cls: z.zoneClass },
        geometry: { type: 'MultiPolygon', coordinates: z.polygons.map((p) => p.map((r) => r.map(([lo, la]) => [dispLon(lo!), la!]))) },
      }));
      (map.getSource('zones') as GeoJSONSource).setData({ type: 'FeatureCollection', features });
      for (const z of zones) {
        const [[w, s], [e, n]] = zoneBoundsRef.current.get(z.zoneId)!;
        const lon = (w + e) / 2;
        // A real button: click or Enter/Space zooms to the zone.
        const d = document.createElement('button'); d.type = 'button'; d.className = `zone-label ${z.zoneClass.toLowerCase()}`;
        d.dataset['zone'] = z.zoneId;
        d.setAttribute('aria-label', `Zoom to zone ${z.zoneId} ${z.name} (${z.zoneClass.toLowerCase()})`);
        d.title = `${z.zoneId} ${z.name} · ${z.zoneClass} · click to zoom`;
        const id = document.createElement('span'); id.className = 'zone-id'; id.textContent = z.zoneId;
        const name = document.createElement('span'); name.className = 'zone-name'; name.textContent = z.name;
        d.append(id, name);
        d.addEventListener('click', (ev) => { ev.stopPropagation(); zoomToZoneRef.current(z.zoneId); });
        const marker = new maplibregl.Marker({ element: d, anchor: 'bottom', offset: [0, -4] }).setLngLat([lon, n]).addTo(map);
        tags.push({ marker, el: d, lon, top: n, bottom: s });
      }
      layout();
    };
    map.on('zoomend', layout); map.on('resize', layout);
    // The 'zones' source exists once the load handler has run. Do not test isStyleLoaded(): it is
    // briefly false while any GeoJSON source is still parsing, and 'load' never fires a second time,
    // so zones arriving in that window were never drawn.
    if (map.getSource('zones')) apply(); else map.once('load', apply);
    return () => { map.off('load', apply); map.off('zoomend', layout); map.off('resize', layout); tags.forEach((t) => t.marker.remove()); };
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
      if (countRef.current) countRef.current.textContent = assets.size.toLocaleString();
      if (alertCountRef.current) alertCountRef.current.textContent = alerted.size.toLocaleString();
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
      <div ref={gridLabelsRef} className="grid-labels" aria-hidden="true" />
      <div className="map-stats" aria-label="Map summary">
        <div className="map-stat"><span ref={countRef} className="map-stat-value">–</span><span className="map-stat-label">assets</span></div>
        <div className="map-stat danger"><span ref={alertCountRef} className="map-stat-value">–</span><span className="map-stat-label">in alert</span></div>
      </div>
      <details className="map-legend" open aria-label="Map legend">
        <summary className="legend-title">Legend</summary>
        <ul>
          <li><i className="sw zone restricted" />Restricted zone</li>
          <li><i className="sw zone advisory" />Advisory zone</li>
          <li><i className="sw arrow surface" />Surface asset</li>
          <li><i className="sw arrow air" />Air asset</li>
          <li><i className="sw ring alerted" />Active alert</li>
          <li><i className="sw ring selected" />Selected</li>
        </ul>
      </details>
      <div ref={cursorRef} className="cursor-pos" aria-hidden="true" />
    </div>
  );
}
