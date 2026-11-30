export interface Coordinates {
  lat: number;
  lng: number;
}

export interface NearestFaultInfo {
  name: string;
  zone: string;
  type: string;
  distanceKm: number;
}

interface FaultFeatureProperties {
  name?: string;
  zone?: string;
  type?: string;
}

interface FaultGeometry {
  type: 'LineString' | 'MultiLineString' | string;
  coordinates: number[][] | number[][][];
}

export interface FaultFeatureCollection {
  type: 'FeatureCollection';
  features: Array<{
    type: 'Feature';
    properties?: FaultFeatureProperties;
    geometry?: FaultGeometry;
  }>;
}

const EARTH_RADIUS_KM = 6371.0088;
const DEG_TO_RAD = Math.PI / 180;
const TURKISH_COMPASS_8 = ['K', 'KD', 'D', 'GD', 'G', 'GB', 'B', 'KB'] as const;

export function haversineDistanceKm(lat1: number, lng1: number, lat2: number, lng2: number): number {
  const dLat = (lat2 - lat1) * DEG_TO_RAD;
  const dLng = (lng2 - lng1) * DEG_TO_RAD;
  const rLat1 = lat1 * DEG_TO_RAD;
  const rLat2 = lat2 * DEG_TO_RAD;

  const sinLat = Math.sin(dLat / 2);
  const sinLng = Math.sin(dLng / 2);
  const a = sinLat * sinLat + Math.cos(rLat1) * Math.cos(rLat2) * sinLng * sinLng;
  const c = 2 * Math.atan2(Math.sqrt(a), Math.sqrt(Math.max(0, 1 - a)));
  return EARTH_RADIUS_KM * c;
}

export function getCardinalDirectionTr(fromLat: number, fromLng: number, toLat: number, toLng: number): string {
  const phi1 = fromLat * DEG_TO_RAD;
  const phi2 = toLat * DEG_TO_RAD;
  const deltaLambda = (toLng - fromLng) * DEG_TO_RAD;

  const y = Math.sin(deltaLambda) * Math.cos(phi2);
  const x = Math.cos(phi1) * Math.sin(phi2) - Math.sin(phi1) * Math.cos(phi2) * Math.cos(deltaLambda);
  const bearingDeg = ((Math.atan2(y, x) * 180) / Math.PI + 360) % 360;
  const index = Math.round(bearingDeg / 45) % 8;
  return TURKISH_COMPASS_8[index];
}

export function formatUserDistance(
  userPos: Coordinates,
  targetLat: number,
  targetLng: number
): { km: number; direction: string; label: string } {
  const km = haversineDistanceKm(userPos.lat, userPos.lng, targetLat, targetLng);
  const direction = getCardinalDirectionTr(userPos.lat, userPos.lng, targetLat, targetLng);
  if (km < 1) {
    return { km, direction, label: '< 1 km' };
  }
  return { km, direction, label: `~${Math.round(km)} km ${direction}` };
}

function pointToSegmentDistanceKm(
  lat: number,
  lng: number,
  aLng: number,
  aLat: number,
  bLng: number,
  bLat: number
): number {
  const cosLat = Math.cos(((lat + aLat + bLat) / 3) * DEG_TO_RAD);
  const ax = aLng * cosLat;
  const ay = aLat;
  const bx = bLng * cosLat;
  const by = bLat;
  const px = lng * cosLat;
  const py = lat;

  const dx = bx - ax;
  const dy = by - ay;
  const lenSq = dx * dx + dy * dy;

  if (lenSq <= 1e-12) {
    return haversineDistanceKm(lat, lng, aLat, aLng);
  }

  const t = Math.max(0, Math.min(1, ((px - ax) * dx + (py - ay) * dy) / lenSq));
  const closestLng = aLng + t * (bLng - aLng);
  const closestLat = aLat + t * (bLat - aLat);
  return haversineDistanceKm(lat, lng, closestLat, closestLng);
}

function minDistanceToLineStringKm(lat: number, lng: number, coords: number[][]): number {
  let minKm = Number.POSITIVE_INFINITY;
  for (let i = 0; i < coords.length - 1; i++) {
    const a = coords[i];
    const b = coords[i + 1];
    if (a.length < 2 || b.length < 2) continue;
    const d = pointToSegmentDistanceKm(lat, lng, a[0], a[1], b[0], b[1]);
    if (d < minKm) {
      minKm = d;
    }
  }
  if (coords.length === 1 && coords[0].length >= 2) {
    return haversineDistanceKm(lat, lng, coords[0][1], coords[0][0]);
  }
  return minKm;
}

export function findNearestFaultFromGeoJson(
  lat: number,
  lng: number,
  collection: FaultFeatureCollection,
  maxDistanceKm = 150
): NearestFaultInfo | null {
  if (!Number.isFinite(lat) || !Number.isFinite(lng)) return null;

  let best: NearestFaultInfo | null = null;

  for (const feature of collection.features) {
    const geom = feature.geometry;
    if (!geom || !geom.coordinates) continue;

    let dist = Number.POSITIVE_INFINITY;
    if (geom.type === 'LineString') {
      dist = minDistanceToLineStringKm(lat, lng, geom.coordinates as number[][]);
    } else if (geom.type === 'MultiLineString') {
      for (const line of geom.coordinates as number[][][]) {
        const lineDist = minDistanceToLineStringKm(lat, lng, line);
        if (lineDist < dist) dist = lineDist;
      }
    }

    if (dist <= maxDistanceKm && (!best || dist < best.distanceKm)) {
      best = {
        name: feature.properties?.name?.trim() || 'Diri Fay Segmenti',
        zone: feature.properties?.zone?.trim() || '',
        type: feature.properties?.type?.trim() || '',
        distanceKm: dist
      };
    }
  }

  return best;
}

let cachedFaultsPromise: Promise<FaultFeatureCollection> | null = null;

export function loadMtaFaults(): Promise<FaultFeatureCollection> {
  if (!cachedFaultsPromise) {
    cachedFaultsPromise = import('../assets/turkey-faults.json').then(
      (mod) => mod.default as unknown as FaultFeatureCollection
    );
  }
  return cachedFaultsPromise;
}

export async function findNearestMtaFault(
  lat: number,
  lng: number,
  maxDistanceKm = 150
): Promise<NearestFaultInfo | null> {
  const collection = await loadMtaFaults();
  return findNearestFaultFromGeoJson(lat, lng, collection, maxDistanceKm);
}
