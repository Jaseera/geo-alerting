// Types follow api/openapi.yaml (fixed contract). Extra endpoints are marked.
export type Role = 'INGEST' | 'OPERATOR' | 'SUPERVISOR';
export type AlertStatus = 'OPEN' | 'CLAIMED' | 'RESOLVED';

export interface LoginResponse {
  accessToken: string; tokenType: string; expiresInSec: number;
  user: { username: string; role: Role };
}
export interface AssetPosition {
  assetId: string; kind?: string | null; reportId: string; observedAt: string; lat: number; lon: number;
  speedKn?: number | null; headingDeg?: number | null; source?: string | null;
}
export type SourceType = 'SATELLITE' | 'GROUND' | 'MOBILE' | 'UNKNOWN';
export interface TrackPoint { reportId: string; observedAt: string; lat: number; lon: number; source?: string | null; sourceType: SourceType }
export interface Alert {
  alertId: string; assetId: string; zoneId: string; status: AlertStatus; openedAt: string;
  triggerReportId: string; triggerObservedAt?: string; claimedBy?: string | null; claimedAt?: string | null;
  resolvedBy?: string | null; resolvedAt?: string | null; resolutionNote?: string | null;
}
export interface Problem { type: string; title: string; status: number; code: string; detail?: string }
/** Extra endpoint GET /api/v1/zones */
export interface ZoneDto { zoneId: string; name: string; zoneClass: 'RESTRICTED' | 'ADVISORY'; polygons: number[][][][] }
/** Extra endpoint GET /api/v1/zones/occupancy */
export interface Occupancy { zoneId: string; name: string; zoneClass: string; assetIds: string[] }
/** Live stream compact row: [assetId, lat, lon, headingDeg, observedAtMs, kind] */
export type LiveRow = [string, number, number, number | null, number, string | null];
export interface LiveAlert extends Alert { version: number }
