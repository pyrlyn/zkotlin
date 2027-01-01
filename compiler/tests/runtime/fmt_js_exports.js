
// The end of the module that run.sh makes of runtime.js for fmt_js_test.mjs: a small memory and the helpers under test.
buf = new ArrayBuffer(65536); _views();
export const js = { kfmt: _kfmt, strtof: _strtof, i64s: _i64s, ffmt: _ffmt,
  format: (fmt, ...a) => { _wstr(16, fmt); return _format(16, a); },
  strtod: s => { _wstr(1024, s); const v = _strtod(1024, 16); return [v, I32[4] - 1024]; } };
