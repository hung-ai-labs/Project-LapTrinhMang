import { test } from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import vm from 'node:vm';

const clientRoot = new URL('../', import.meta.url);
const typescript = await import(new URL('./node_modules/typescript/lib/typescript.js', clientRoot).href);

function compile(file, context) {
  const code = typescript.transpileModule(readFileSync(new URL(file, clientRoot), 'utf8'), {
    compilerOptions: { module: typescript.ModuleKind.CommonJS, target: typescript.ScriptTarget.ES2022 },
  }).outputText;
  vm.runInNewContext(code, context);
  return context.exports;
}

const NEAREST = {
  success: true,
  data: {
    ward: { id: '00007', name: 'Phường Ngọc Hà', province_id: '01' },
    province: { id: '01', name: 'Hà Nội' },
    distance_km: 1.4,
    match_type: 'nearest',
  },
};

/** Builds geolocate.ts on top of a real api.ts whose fetch is replaced by `fetch`. */
function build({ fetch, isSecureContext = true }) {
  const calls = [];
  const api = compile('src/lib/api.ts', {
    exports: {}, AbortSignal, AbortController, JSON, Math, Number, Object, Error, TypeError, Promise, console,
    fetch: (url, init) => {
      calls.push({ url, init });
      return fetch(url, init);
    },
  });
  const geolocate = compile('src/lib/geolocate.ts', {
    exports: {},
    require: (name) => (name === './api' ? api : {}),
    window: { isSecureContext },
    navigator: { geolocation: undefined },
    JSON, Math, Number, Object, Error, TypeError, Promise, console,
  });
  return { geolocate, calls };
}

const granted = (latitude, longitude) => ({
  getCurrentPosition: (onSuccess) => onSuccess({ coords: { latitude, longitude } }),
});
const refused = (code) => ({
  getCurrentPosition: (_onSuccess, onError) => onError({ code }),
});

test('a granted position resolves to the nearest ward', async () => {
  const { geolocate, calls } = build({
    fetch: async () => new Response(JSON.stringify(NEAREST), { status: 200 }),
  });
  const result = await geolocate.locateNearestWard(undefined, granted(21.0375, 105.8342));

  assert.equal(result.ok, true);
  assert.equal(result.ward.id, '00007');
  assert.equal(result.province.name, 'Hà Nội');
  assert.equal(calls.length, 1);
  assert.equal(calls[0].url, '/api/v1/geography/nearest-ward');
  assert.deepEqual(JSON.parse(calls[0].init.body), { latitude: 21.0375, longitude: 105.8342 });
});

test('a refused permission reports a readable reason and never calls the server', async () => {
  const { geolocate, calls } = build({
    fetch: async () => { throw new Error('must not be reached'); },
  });
  const result = await geolocate.locateNearestWard(undefined, refused(1));

  assert.equal(result.ok, false);
  assert.match(result.reason, /từ chối/);
  assert.equal(calls.length, 0, 'a refused prompt must not reach the API');
});

test('a timed out position is reported without throwing', async () => {
  const { geolocate } = build({ fetch: async () => { throw new Error('must not be reached'); } });
  const result = await geolocate.locateNearestWard(undefined, refused(3));

  assert.equal(result.ok, false);
  assert.match(result.reason, /Quá thời gian/);
});

test('a server failure degrades to the API message instead of an exception', async () => {
  const { geolocate } = build({
    fetch: async () => new Response(
      JSON.stringify({ success: false, error: { message: 'Chưa có phường/xã có tọa độ.' } }),
      { status: 404 },
    ),
  });
  const result = await geolocate.locateNearestWard(undefined, granted(21, 105));

  assert.equal(result.ok, false);
  assert.equal(result.reason, 'Chưa có phường/xã có tọa độ.');
});

test('plain HTTP is detected up front so the user is told to pick manually', () => {
  const { geolocate } = build({
    fetch: async () => { throw new Error('must not be reached'); },
    isSecureContext: false,
  });
  assert.equal(geolocate.browserGeolocator(), null);
});

test('an auto selection is relocated on the next visit, a manual one is kept', () => {
  const realtime = compile('src/lib/realtime.ts', { exports: {}, Math, Number, JSON });
  const catalogModule = compile('src/lib/catalog.ts', {
    exports: {},
    require: (name) => (name === './realtime' ? realtime : {}),
    AbortSignal, AbortController, setTimeout, clearTimeout, setInterval, clearInterval,
    JSON, Math, Number, Object, Error, TypeError, Promise, console,
  });
  const { readSelection, writeSelection } = catalogModule;
  const map = new Map();
  const storage = {
    getItem: (key) => (map.has(key) ? map.get(key) : null),
    setItem: (key, value) => map.set(key, String(value)),
    removeItem: (key) => map.delete(key),
  };

  assert.equal(readSelection(storage).source, 'auto', 'a first visit may be located');

  writeSelection({ provinceId: '01', wardId: '00007', wardName: 'Ngọc Hà', source: 'auto' }, storage);
  assert.equal(readSelection(storage).source, 'auto');

  writeSelection({ provinceId: '48', wardId: '20001', wardName: 'Hải Châu', source: 'manual' }, storage);
  assert.equal(readSelection(storage).source, 'manual', 'a manual pick survives a reload');

  // Stored before the field existed: only the dropdowns could have produced it.
  map.set('weather-stream.selection', JSON.stringify({ provinceId: '48', wardId: '20001', wardName: 'Hải Châu' }));
  assert.equal(readSelection(storage).source, 'manual');
});
