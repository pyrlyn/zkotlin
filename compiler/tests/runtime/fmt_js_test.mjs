// The number formatting of compiler/runtime/js/runtime.js against the C one: reads the lines of `fmt_test --list N` on
// stdin (see list_fp in fmt_test.c) and formats the same bits with the JavaScript helpers. Run by run.sh.
import { readFileSync } from "node:fs";
import { createInterface } from "node:readline";

const source = readFileSync(new URL("../../runtime/js/runtime.js", import.meta.url), "utf8");
const js = new Function(`${source}
buf = new ArrayBuffer(65536); _views();
return { kfmt: _kfmt, strtof: _strtof, i64s: _i64s, ffmt: _ffmt,
  format: (fmt, ...a) => { _wstr(16, fmt); return _format(16, a); },
  strtod: s => { _wstr(1024, s); const v = _strtod(1024, 16); return [v, I32[4] - 1024]; } };`)();

let checked = 0, failed = 0;
function check(what, got, want) {
  checked++;
  if (!Object.is(got, want) && failed++ < 20) console.log(`FAIL ${what}: want ${want} got ${got}`);
}

const words = new DataView(new ArrayBuffer(8));
const conversions = ["e", "f", "g"].flatMap(c => [0, 1, 2, 6, 17].map(p => [c, p]));
let complete = false;
for await (const line of createInterface({ input: process.stdin })) {
  const [kind, bits, text, ...more] = line.split(" ");
  if (kind === "end") { complete = true; continue; }
  const hi = parseInt(bits.slice(0, 8), 16) | 0, lo = parseInt(bits.slice(8), 16) | 0;
  if (kind === "i") {
    check(`signed ${bits}`, js.i64s(lo, hi, 0), text);
    check(`unsigned ${bits}`, js.i64s(lo, hi, 1), more[0]);
    continue;
  }
  words.setInt32(0, hi); words.setInt32(4, lo);
  const x = words.getFloat64(0);
  check(`${kind} ${bits}`, js.kfmt(x, kind === "f" ? js.strtof : 0), text);
  if (kind === "f" || !isFinite(x)) continue;
  conversions.forEach(([c, p], k) => check(`%.${p}${c} of ${bits}`, js.ffmt(x, c, p, ""), more[k]));
  const hex = more[conversions.length], subnormal = x !== 0 && Math.abs(x) < 2 ** -1022;
  if (!subnormal) check(`%a of ${bits}`, js.ffmt(x, "a", -1, ""), hex);
  check(`strtod of %a of ${bits}`, js.strtod(js.ffmt(x, "a", -1, ""))[0], x);
}
if (!complete) { console.log("FAIL the list of fmt_test is not complete"); failed++; }

// What C libraries write differently, or a list of values does not show: the glibc text.
for (const [fmt, x, want] of [["%a", 2 ** -1074, "0x0.0000000000001p-1022"], ["%.1a", 1.03125, "0x1.0p+0"], ["%.1a", 1.09375, "0x1.2p+0"],
  ["%.0a", 1.75, "0x2p+0"], ["%#a", 1, "0x1.p+0"], ["%.15a", 1.5, "0x1.800000000000000p+0"], ["%A", 255.5, "0X1.FFP+7"],
  ["%012a", -1.5, "-0x0001.8p+0"], ["%-9a|", 2, "0x1p+1   |"], ["%08.2f", -1.5, "-0001.50"], ["%5a", Infinity, "  inf"]]) check(fmt, js.format(fmt, x), want);
for (const [s, value, used] of [["0x1p3", 8, 5], ["-0X1.8P+1x", -3, 9], ["0xff.8", 255.5, 6], ["0x.8p1", 1, 6], ["0x", 0, 1], ["0xg", 0, 1],
  ["0x1p+", 1, 3], ["-0x0p0", -0, 6], ["0x1p1024", Infinity, 8], ["0x1.fffffffffffff8p1023", Infinity, 23], ["0x1.fffffffffffff7p1023", Number.MAX_VALUE, 23],
  ["0x1p-1075", 0, 9], ["0x1.8p-1075", 2 ** -1074, 11], ["0x1.00000000000008p0", 1, 20], ["0x1.00000000000018p0", 1 + 2 ** -51, 20],
  ["0x0p99999", 0, 9], ["0x1p-99999999999", 0, 16], ["12.5e1z", 125, 6]]) {
  const [v, n] = js.strtod(s);
  check(`strtod ${s}`, v, value); check(`strtod ${s}, bytes read`, n, used);
}
console.log(`${failed ? "FAIL" : "PASS"} fmt_js_test: ${checked} checked, ${failed} failed`);
process.exitCode = failed ? 1 : 0;
