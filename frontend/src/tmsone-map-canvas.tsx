import { useEffect, useRef, useState } from 'react'
import { GeoJSONSource, LngLatBounds, Map, NavigationControl, Popup, setWorkerUrl } from 'maplibre-gl'
import type { MapLayerMouseEvent, StyleSpecification } from 'maplibre-gl'
import type { Feature, FeatureCollection, LineString, Point } from 'geojson'
import workerUrl from 'maplibre-gl/dist/maplibre-gl-worker.mjs?worker&url'
import 'maplibre-gl/dist/maplibre-gl.css'
import type { MapCoordinate, MapPoint, TmsOneMapProps } from './tmsone-map'

const streetOrigin = 'https://tiles.openfreemap.org'
const localStyle: StyleSpecification = {
  version: 8,
  sources: {},
  layers: [{ id: 'background', type: 'background', paint: { 'background-color': '#edf3f7' } }],
}
const markerLayer = 'tmsone-positions'
const routesLayer = 'tmsone-route'

type CanvasProps = Omit<TmsOneMapProps, 'fallback' | 'points' | 'route'> & {
  street: boolean
  points: MapPoint[]
  route: readonly MapCoordinate[]
  onFailure: () => void
}

function mapData(points: MapPoint[], route: readonly MapCoordinate[], selectedId?: string): FeatureCollection<Point | LineString> {
  const features: Feature<Point | LineString>[] = points.map(p => ({
    type: 'Feature', id: p.id,
    geometry: { type: 'Point', coordinates: [p.longitude, p.latitude] },
    properties: { id: p.id, tone: p.tone ?? 'normal', selected: p.id === selectedId },
  }))
  if (route.length > 1) features.push({
    type: 'Feature', geometry: { type: 'LineString', coordinates: route.map(([lng, lat]) => [lng, lat]) }, properties: {},
  })
  return { type: 'FeatureCollection', features }
}

export default function MapCanvas({ locale, label, street, points, route, selectedId, onSelect, onFailure }: CanvasProps) {
  const host = useRef<HTMLDivElement>(null)
  const mapRef = useRef<Map | null>(null)
  const latest = useRef({ points, route, selectedId, onSelect, onFailure })
  latest.current = { points, route, selectedId, onSelect, onFailure }
  const [loading, setLoading] = useState(true)

  useEffect(() => {
    const container = host.current
    if (!container) return
    let map: Map
    try {
      setWorkerUrl(workerUrl)
      map = new Map({
        container, style: street ? streetOrigin + '/styles/liberty' : localStyle,
        center: [54.8, 24.7], zoom: 6.35, maxZoom: 19, renderWorldCopies: false,
        attributionControl: false, scrollZoom: false, pitchWithRotate: false,
        dragRotate: false, touchPitch: false, doubleClickZoom: false,
        locale: locale === 'ar' ? {
          'NavigationControl.ZoomIn': 'تكبير', 'NavigationControl.ZoomOut': 'تصغير',
          'NavigationControl.ResetBearing': 'إعادة اتجاه الخريطة إلى الشمال',
          'Map.Title': label,
        } : { 'Map.Title': label },
        transformRequest: (url) => {
          const target = new URL(url, window.location.origin)
          if (!street || target.origin !== streetOrigin) {
            return { url: 'data:application/json,{}' }
          }
          return { url, credentials: 'same-origin', referrerPolicy: 'no-referrer' }
        },
      })
    } catch {
      latest.current.onFailure()
      return
    }
    mapRef.current = map
    let loaded = false
    let failed = false
    function fail() {
      if (loaded || failed) return
      failed = true
      latest.current.onFailure()
    }
    const timer = window.setTimeout(fail, 12000)
    const popup = new Popup({ closeButton: false })

    function onClick(event: MapLayerMouseEvent) {
      const value = event.features?.[0]?.properties.id
      const point = latest.current.points.find(item => item.id === value)
      if (!point) return
      if (point.selectable !== false) latest.current.onSelect?.(point.id)
      popup.setLngLat([point.longitude, point.latitude]).setText(point.title).addTo(map)
    }

    map.on('load', () => {
      if (failed) return
      loaded = true
      window.clearTimeout(timer)
      const visible = latest.current
      map.addSource('tmsone-local-data', { type: 'geojson', data: mapData(visible.points, visible.route, visible.selectedId) })
      map.addLayer({ id: routesLayer, type: 'line', source: 'tmsone-local-data',
        filter: ['==', ['geometry-type'], 'LineString'],
        layout: { 'line-cap': 'round', 'line-join': 'round' },
        paint: { 'line-color': '#1565ce', 'line-width': 5, 'line-opacity': .92 },
      })
      map.addLayer({ id: markerLayer, type: 'circle', source: 'tmsone-local-data',
        filter: ['==', ['geometry-type'], 'Point'],
        paint: {
          'circle-color': ['case', ['==', ['get', 'tone'], 'warning'], '#c15021', '#127587'],
          'circle-radius': ['case', ['==', ['get', 'selected'], true], 9, 6],
          'circle-stroke-color': ['case', ['==', ['get', 'selected'], true], '#0e3765', '#ffffff'],
          'circle-stroke-width': 2,
        },
      })
      map.on('click', markerLayer, onClick)
      map.on('mouseenter', markerLayer, () => { map.getCanvas().style.cursor = 'pointer' })
      map.on('mouseleave', markerLayer, () => { map.getCanvas().style.cursor = '' })
      if (!street) {
        const bounds = new LngLatBounds()
        visible.route.forEach(([lng, lat]) => bounds.extend([lng, lat]))
        visible.points.forEach(point => bounds.extend([point.longitude, point.latitude]))
        if (!bounds.isEmpty()) map.fitBounds(bounds, { padding: 48, maxZoom: 10, duration: 0 })
      }
      setLoading(false)
    })
    map.on('error', fail)
    map.addControl(new NavigationControl({ showCompass: false }), locale === 'ar' ? 'top-left' : 'top-right')

    return () => {
      window.clearTimeout(timer)
      mapRef.current = null
      popup.remove()
      map.remove()
    }
  }, [label, locale, street])

  useEffect(() => {
    const source = mapRef.current?.getSource('tmsone-local-data')
    if (source instanceof GeoJSONSource) source.setData(mapData(points, route, selectedId))
  }, [points, route, selectedId])

  return <div className="tmsone-map-frame">
    <div ref={host} className="tmsone-map-canvas" role="region" aria-label={label} aria-busy={loading || undefined} />
    {loading && <p role="status" className="tmsone-map-note">{locale === 'ar' ? 'جارٍ تحميل الخريطة…' : 'Loading map…'}</p>}
  </div>
}
