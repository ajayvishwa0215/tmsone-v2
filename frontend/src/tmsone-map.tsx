import { lazy, Suspense, useState } from 'react'
import type { ReactNode } from 'react'
import type { Locale } from './transport-model'
import './tmsone-map.css'

const MapCanvas = lazy(() => import('./tmsone-map-canvas'))

export type MapPoint = {
  id: string
  longitude: number
  latitude: number
  title: string
  tone?: 'normal' | 'warning'
  label?: string
  selectable?: boolean
}

export type MapCoordinate = readonly [longitude: number, latitude: number]

export type TmsOneMapProps = {
  locale: Locale
  label: string
  points?: MapPoint[]
  route?: readonly MapCoordinate[]
  selectedId?: string
  onSelect?: (id: string) => void
  fallback?: ReactNode
}

export function isMapCoordinate(longitude: number, latitude: number) {
  return Number.isFinite(longitude) && Number.isFinite(latitude)
    && Math.abs(longitude) <= 180 && Math.abs(latitude) <= 90
}

export function TmsOneMap({ locale, label, points = [], route = [], selectedId, onSelect, fallback }: TmsOneMapProps) {
  const [street, setStreet] = useState(false)
  const [failure, setFailure] = useState<'street' | 'map'>()
  const t = (en: string, ar: string) => locale === 'ar' ? ar : en
  const mapPoints = points.filter(point => isMapCoordinate(point.longitude, point.latitude))
  const path = route.every(([lng, lat]) => isMapCoordinate(lng, lat)) ? route : []
  const showMap = failure !== 'map' && (street || mapPoints.length > 0 || path.length > 1)
  const empty = fallback ?? <p className="tmsone-map-note">{t('No geographic positions are available.', 'لا تتوفر مواقع جغرافية.')}</p>

  function onFailure() {
    if (street) {
      setFailure('street')
      setStreet(false)
    } else {
      setFailure('map')
    }
  }

  return <div className="tmsone-map">
    <div className="tmsone-map-toolbar">
      <span className="tmsone-map-view">{street ? t('OpenFreeMap streets', 'شوارع OpenFreeMap')
        : t('Local view', 'العرض المحلي')}</span>
      <button type="button" className="small-button" aria-pressed={street} onClick={() => {
        setFailure(undefined)
        setStreet(enabled => !enabled)
      }}>{street ? t('Hide street map', 'إخفاء خريطة الشوارع') : t('Show street map', 'إظهار خريطة الشوارع')}</button>
    </div>
    {showMap ? <Suspense fallback={<p role="status" className="tmsone-map-note">{t('Loading map…', 'جارٍ تحميل الخريطة…')}</p>}>
      <MapCanvas key={street ? 'streets' : 'local'} label={label} locale={locale} street={street} points={mapPoints}
        route={path} selectedId={selectedId} onSelect={onSelect} onFailure={onFailure} />
    </Suspense> : empty}
    {failure && <p className="tmsone-map-note" role="status">{failure === 'street'
      ? t('Street tiles are unavailable. You can still use the local view.', 'بلاطات الشوارع غير متاحة. يمكنك متابعة استخدام العرض المحلي.')
      : t('The map renderer is unavailable in this browser.', 'محرك عرض الخريطة غير متاح في هذا المتصفح.')}</p>}
    {showMap && mapPoints.length > 0 && <details className="tmsone-map-positions">
      <summary>{t('Mapped locations', 'المواقع المعروضة على الخريطة')}</summary>
      <ul>{mapPoints.map(point => <li key={point.id}>{onSelect && point.selectable !== false
        ? <button type="button" className="small-button" onClick={() => onSelect(point.id)}
          aria-pressed={selectedId === point.id}><bdi>{point.label ?? point.title}</bdi></button>
        : <bdi>{point.label ?? point.title}</bdi>}</li>)}</ul>
    </details>}
    {(street || path.length>1) && <p className="tmsone-map-attribution">
      {street&&<><a href="https://openfreemap.org/" target="_blank" rel="noreferrer">OpenFreeMap</a>
        {' · '}<a href="https://openmaptiles.org/" target="_blank" rel="noreferrer">© OpenMapTiles</a>{' · '}</>}
      <a href="https://www.openstreetmap.org/copyright" target="_blank" rel="noreferrer">© {t('OpenStreetMap contributors', 'المساهمون في OpenStreetMap')}</a>
    </p>}
  </div>
}
