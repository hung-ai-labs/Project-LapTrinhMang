// Browser geolocation reduced to the one answer the dashboard needs: which ward is the user in.
// Every failure comes back as a readable Vietnamese reason instead of an exception, because losing
// the location is normal (refused permission, no GPS, plain HTTP) and must never break the page.
import { ApiError, post, type NearestWard, type Province, type Ward } from "./api";

export const GEOLOCATION_TIMEOUT_MS = 12000;
/** A position from the last five minutes is close enough and skips a second GPS fix. */
const MAX_POSITION_AGE_MS = 300000;

const PERMISSION_DENIED = 1;
const POSITION_UNAVAILABLE = 2;
const TIMEOUT = 3;

export interface Coordinates {
  latitude: number;
  longitude: number;
}

/** The slice of navigator.geolocation we use, narrowed so tests can pass a stub. */
export interface Geolocator {
  getCurrentPosition(
    onSuccess: (position: { coords: Coordinates }) => void,
    onError: (error: { code: number }) => void,
    options?: PositionOptions,
  ): void;
}

export type LocateResult =
  | { ok: true; ward: Ward; province: Province; distanceKm: number }
  | { ok: false; reason: string };

export function browserGeolocator(): Geolocator | null {
  try {
    if (typeof navigator === "undefined" || !navigator.geolocation) return null;
    // Browsers only expose a position over HTTPS or on localhost. Checking up front turns a
    // confusing permission error into advice the developer can act on.
    if (typeof window !== "undefined" && window.isSecureContext === false) return null;
    return navigator.geolocation;
  } catch {
    return null;
  }
}

/**
 * Asks the browser where the user is, then asks the server which ward that lands in.
 * @param signal aborts the server lookup; the browser prompt has its own timeout.
 */
export async function locateNearestWard(
  signal?: AbortSignal,
  geolocator: Geolocator | null = browserGeolocator(),
): Promise<LocateResult> {
  if (!geolocator) {
    return {
      ok: false,
      reason: "Không dùng được định vị (cần HTTPS hoặc localhost). Hãy chọn tỉnh/phường thủ công.",
    };
  }
  let coordinates: Coordinates;
  try {
    coordinates = await currentCoordinates(geolocator);
  } catch (error) {
    return { ok: false, reason: error instanceof Error ? error.message : "Không lấy được vị trí." };
  }
  try {
    const found = await post<NearestWard>("/geography/nearest-ward", coordinates, signal);
    return {
      ok: true, ward: found.ward, province: found.province, distanceKm: found.distance_km,
    };
  } catch (error) {
    return {
      ok: false,
      reason: error instanceof ApiError
        ? error.message
        : "Không tra được phường/xã gần vị trí của bạn.",
    };
  }
}

function currentCoordinates(geolocator: Geolocator): Promise<Coordinates> {
  return new Promise((resolve, reject) => {
    geolocator.getCurrentPosition(
      (position) => resolve({
        latitude: position.coords.latitude, longitude: position.coords.longitude,
      }),
      (error) => reject(new Error(describe(error.code))),
      // Ward-level accuracy does not need the GPS radio, which costs battery and seconds.
      {
        enableHighAccuracy: false,
        timeout: GEOLOCATION_TIMEOUT_MS,
        maximumAge: MAX_POSITION_AGE_MS,
      },
    );
  });
}

function describe(code: number): string {
  if (code === PERMISSION_DENIED)
    return "Bạn đã từ chối quyền vị trí. Hãy chọn tỉnh/phường thủ công.";
  if (code === POSITION_UNAVAILABLE) return "Thiết bị chưa xác định được vị trí.";
  if (code === TIMEOUT) return "Quá thời gian chờ khi xác định vị trí.";
  return "Không lấy được vị trí của bạn.";
}
