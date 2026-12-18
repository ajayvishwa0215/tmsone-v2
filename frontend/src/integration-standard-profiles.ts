import type { Mapping } from './integration-center-model'

type SampleValue = string | number | { [path: string]: SampleValue }
type SampleObject = { [path: string]: SampleValue }
type Field = Mapping & { accept: (value: SampleValue | undefined) => boolean }
type Profile = {
  key: string
  provider: 'GPS_TELEMATICS' | 'MAPS'
  direction: 'INBOUND' | 'BIDIRECTIONAL'
  domains: readonly string[]
  credentialHint: string
  example: SampleObject
  fields: readonly Field[]
}

const identifier = (value: SampleValue | undefined) => typeof value === 'string' && value.trim().length > 0
const range = (min: number, max: number) => (value: SampleValue | undefined) =>
  typeof value === 'number' && Number.isFinite(value) && value >= min && value <= max
const nonNegative = range(0, Infinity)
const latitude = range(-90, 90)
const longitude = range(-180, 180)
const utcInstant = (value: SampleValue | undefined) => {
  if (typeof value !== 'string' || !/^\d{4}-\d{2}-\d{2}T\d{2}:\d{2}:\d{2}(\.\d{3})?Z$/.test(value)) return false
  const time = new Date(value)
  const canonical = value.length === 20 ? value.slice(0, -1) + '.000Z' : value
  return Number.isFinite(time.valueOf()) && time.toISOString() === canonical
}

export const standardConnectorProfiles: readonly Profile[] = [
  {
    key: 'gps-standard',
    provider: 'GPS_TELEMATICS',
    direction: 'INBOUND',
    domains: ['POSITION', 'ODOMETER'],
    credentialHint: 'vault:tmsone/gps',
    example: {
      vehicleId: 'vehicle-001',
      observedAt: '2026-12-07T06:30:00Z',
      latitude: 25.195,
      longitude: 55.271,
      speedKph: 63,
      odometerKm: 111019.3,
    },
    fields: [
      { source: 'vehicleId', target: 'vehicle.externalId', accept: identifier },
      { source: 'observedAt', target: 'position.observedAt', accept: utcInstant },
      { source: 'latitude', target: 'position.latitude', accept: latitude },
      { source: 'longitude', target: 'position.longitude', accept: longitude },
      { source: 'speedKph', target: 'position.speedKph', accept: nonNegative },
      { source: 'odometerKm', target: 'vehicle.odometerKm', accept: nonNegative },
    ],
  },
  {
    key: 'maps-standard',
    provider: 'MAPS',
    direction: 'BIDIRECTIONAL',
    domains: ['DISTANCE_AND_TRAFFIC'],
    credentialHint: 'vault:tmsone/maps',
    example: {
      routeId: 'route-001',
      origin: { latitude: 25.195, longitude: 55.271 },
      destination: { latitude: 25.258, longitude: 55.332 },
      distanceMeters: 34800,
      durationSeconds: 2480,
      trafficDurationSeconds: 2940,
    },
    fields: [
      { source: 'routeId', target: 'route.externalId', accept: identifier },
      { source: 'origin.latitude', target: 'route.origin.latitude', accept: latitude },
      { source: 'origin.longitude', target: 'route.origin.longitude', accept: longitude },
      { source: 'destination.latitude', target: 'route.destination.latitude', accept: latitude },
      { source: 'destination.longitude', target: 'route.destination.longitude', accept: longitude },
      { source: 'distanceMeters', target: 'route.distanceMeters', accept: nonNegative },
      { source: 'durationSeconds', target: 'route.durationSeconds', accept: nonNegative },
      { source: 'trafficDurationSeconds', target: 'route.trafficDurationSeconds', accept: nonNegative },
    ],
  },
]

export type StandardConnectorProfile = (typeof standardConnectorProfiles)[number]

export const profileMappings = (profile: StandardConnectorProfile): Mapping[] =>
  profile.fields.map(({ source, target }) => ({ source, target }))

function sampleValue(fixture: SampleObject, path: string) {
  let item: SampleValue | undefined = fixture
  for (const segment of path.split('.')) {
    if (!item || typeof item !== 'object' || !Object.hasOwn(item, segment)) return undefined
    item = item[segment]
  }
  return item
}

export function validateConnectorSample(profile: StandardConnectorProfile, mappings: Mapping[], fixture = profile.example) {
  const sources = new Map(mappings.map(mapping => [mapping.target.toLowerCase(), mapping.source]))
  return profile.fields.map(({ target, accept }) => {
    const source = sources.get(target.toLowerCase())
    const value = source === undefined ? undefined : sampleValue(fixture, source)
    return { target, source, value: typeof value === 'object' ? undefined : value, valid: accept(value) }
  })
}
