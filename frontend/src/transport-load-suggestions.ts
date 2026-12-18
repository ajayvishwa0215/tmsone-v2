import { branchInstant } from './regional'
import type { Order, Resource, Trip } from './transport-model'

const sharedServices = new Set(['STANDARD', 'PART_LOAD', 'MULTI_DROP', 'PRIMARY', 'SECONDARY', 'LAST_MILE', 'INTER_BRANCH'])
const pickupTolerance = 60 * 60 * 1000
const maximumOrders = 100
const maximumSuggestions = 4

type LaneOrder = {
  order: Order
  pickup: number
  delivery: number
  weightKg: number
  palletThousandths: number
}

type PlanningVehicle = { vehicle: Resource; weightKg: number; palletThousandths: number }
type LaneEstimate = { reference: string; plannedDispatchAt: string; distanceKm: number; durationMinutes: number }

export type LoadSuggestion = {
  orders: Order[]
  vehicle: Resource
  equipment: string
  weightTonnes: number
  pallets: number
  utilization: number
  firstPickupAt: string
  lastPickupAt: string
  earliestDeliveryAt: string | null
  laneEstimate?: LaneEstimate
}

function timestamp(value: string | null | undefined) {
  return branchInstant(value)
}

function laneKey(pickup: string, delivery: string) {
  const normalize = (value: string) => value.trim().replace(/\s+/g, ' ').toLowerCase()
  return JSON.stringify([normalize(pickup), normalize(delivery)])
}

function requiredEquipment(first: string, second: string) {
  if (first === 'ANY') return second
  return second === 'ANY' || first === second ? first : null
}

function latestLaneEstimates(trips: Trip[]) {
  const lanes = new Map<string, { estimatedAt: number; estimate: LaneEstimate }[]>()
  for (const trip of trips) {
    const route = trip.route
    const estimatedAt = timestamp(trip.plannedDispatchAt)
    if (!route || !trip.plannedDispatchAt || !Number.isFinite(estimatedAt) || !['DELIVERED', 'CLOSED'].includes(trip.status)
      || !Number.isFinite(route.distanceKm) || route.distanceKm <= 0 || !Number.isFinite(route.durationMinutes) || route.durationMinutes <= 0
      || trip.stops.length !== 2) continue
    const [first, last] = [...trip.stops].sort((a, b) => a.sequence - b.sequence)
    if (first.type !== 'PICKUP' || last.type !== 'DELIVERY') continue
    const lane = laneKey(first.location, last.location)
    const entries = lanes.get(lane) ?? []
    entries.push({ estimatedAt, estimate: {
      reference: trip.reference, plannedDispatchAt: trip.plannedDispatchAt, distanceKm: route.distanceKm, durationMinutes: route.durationMinutes,
    } })
    lanes.set(lane, entries)
  }
  for (const entries of lanes.values()) entries.sort((a, b) => b.estimatedAt - a.estimatedAt || a.estimate.reference.localeCompare(b.estimate.reference))
  return lanes
}

function vehicleLoad(window: LaneOrder[], { vehicle, weightKg, palletThousandths }: PlanningVehicle, laneEstimate?: LaneEstimate): LoadSuggestion | null {
  const anchor = window[0]
  const vehicleEquipment = vehicle.equipment || 'ANY'
  if (!requiredEquipment(vehicleEquipment, anchor.order.equipment) || anchor.weightKg > weightKg || anchor.palletThousandths > palletThousandths) return null

  const orders = [anchor.order]
  let equipment = anchor.order.equipment
  let totalWeight = anchor.weightKg
  let totalPallets = anchor.palletThousandths
  let latestPickup = anchor.order.pickupAt!
  let earliestDelivery = anchor.delivery
  let earliestDeliveryAt = anchor.order.deliveryAt
  const travelTime = (laneEstimate?.durationMinutes ?? 0) * 60 * 1000

  for (const next of window.slice(1)) {
    const approximateArrival = next.pickup + travelTime
    if (orders.length === maximumOrders || next.pickup >= earliestDelivery || approximateArrival > earliestDelivery) break
    const match = requiredEquipment(equipment, next.order.equipment)
    if (!match || !requiredEquipment(vehicleEquipment, match) || totalWeight + next.weightKg > weightKg
      || totalPallets + next.palletThousandths > palletThousandths || approximateArrival > next.delivery) continue
    orders.push(next.order)
    equipment = match
    totalWeight += next.weightKg
    totalPallets += next.palletThousandths
    latestPickup = next.order.pickupAt!
    if (next.delivery < earliestDelivery) {
      earliestDelivery = next.delivery
      earliestDeliveryAt = next.order.deliveryAt
    }
  }

  if (orders.length < 2) return null
  return {
    orders, vehicle, equipment, weightTonnes: totalWeight / 1000, pallets: totalPallets / 1000,
    utilization: Math.max(totalWeight / weightKg, palletThousandths ? totalPallets / palletThousandths : 0),
    firstPickupAt: anchor.order.pickupAt!, lastPickupAt: latestPickup, earliestDeliveryAt, laneEstimate,
  }
}

export function suggestConsolidatedLoads(orders: Order[], resources: Resource[], trips: Trip[]): LoadSuggestion[] {
  const vehicles = resources.filter(vehicle => vehicle.availability === 'AVAILABLE' && (vehicle.capacityTonnes ?? 0) > 0)
    .map(vehicle => ({ vehicle, weightKg: Math.round(vehicle.capacityTonnes! * 1000), palletThousandths: (vehicle.capacityPallets ?? 0) * 1000 }))
  if (!vehicles.length || orders.length < 2) return []
  const lanes = new Map<string, LaneOrder[]>()
  for (const order of orders) {
    if (order.status !== 'BOOKED' || order.loadId || order.tripId || !sharedServices.has(order.serviceType)) continue
    const pickup = timestamp(order.pickupAt)
    const delivery = order.deliveryAt ? timestamp(order.deliveryAt) : Infinity
    if (!Number.isFinite(pickup) || !(delivery > pickup) || !order.pickupLocation.trim() || !order.deliveryLocation.trim()) continue
    const key = JSON.stringify([laneKey(order.pickupLocation, order.deliveryLocation), order.serviceType])
    const lane = lanes.get(key) ?? []
    lane.push({ order, pickup, delivery, weightKg: Math.round(order.weightTonnes * 1000),
      palletThousandths: /^pallets?$/i.test(order.unit) ? Math.round(order.quantity * 1000) : 0 })
    lanes.set(key, lane)
  }

  const compare = (a: LoadSuggestion, b: LoadSuggestion) => timestamp(a.firstPickupAt) - timestamp(b.firstPickupAt)
    || b.orders.length - a.orders.length || b.utilization - a.utilization || a.vehicle.code.localeCompare(b.vehicle.code)
  const matches = new Map<string, LoadSuggestion>()
  const estimates = latestLaneEstimates(trips)
  for (const lane of lanes.values()) {
    lane.sort((a, b) => a.pickup - b.pickup || a.delivery - b.delivery || a.order.reference.localeCompare(b.order.reference))
    const first = lane[0].order
    const laneEstimates = estimates.get(laneKey(first.pickupLocation, first.deliveryLocation))
    let end = 0
    for (let start = 0; start < lane.length - 1; start++) {
      const anchor = lane[start]
      while (end < lane.length && lane[end].pickup - anchor.pickup <= pickupTolerance) end++
      if (end - start < 2) continue
      const window = lane.slice(start, end)
      const laneEstimate = laneEstimates?.find(entry => entry.estimatedAt < anchor.pickup)?.estimate
      for (const vehicle of vehicles) {
        const suggestion = vehicleLoad(window, vehicle, laneEstimate)
        if (!suggestion) continue
        const key = JSON.stringify(suggestion.orders.map(order => order.id).sort())
        const existing = matches.get(key)
        if (!existing || compare(suggestion, existing) < 0) matches.set(key, suggestion)
      }
    }
  }

  return [...matches.values()].sort(compare).slice(0, maximumSuggestions)
}
