// Types for squint's clojure.math (math.js), a port of cljs.math. Every function takes and returns numbers.

export const E: number;
export const PI: number;
export const DEGREES_TO_RADIANS: number;
export const RADIANS_TO_DEGREES: number;
export const TWO_TO_THE_52: number;
export const SIGNIFICAND_WIDTH32: number;
export const EXP_BIAS: number;
export const EXP_BITMASK32: number;
export const EXP_MAX: number;
export const EXP_MIN: number;
export const little_endian_QMARK_: boolean;
export const HI: 0 | 1;
export const LO: 0 | 1;
export const INT32_MASK: number;
export const INT32_NON_SIGN_BIT: number;
export const INT32_NON_SIGN_BITS: number;
/** Negative zero followed by positive zero. */
export const Zero: Float64Array;
export const xpos: number;
export const ypos: number;
export const HI_x: number;
export const LO_x: number;
export const HI_y: number;
export const LO_y: number;
export const MAX_SCALE: number;
export const two_to_the_double_scale_up: number;
export const two_to_the_double_scale_down: number;

export function get_little_endian(): boolean;
/** Unsigned 32-bit a < b. */
export function u_LT_(a: number, b: number): boolean;
export function sin(a: number): number;
export function cos(a: number): number;
export function tan(a: number): number;
export function asin(a: number): number;
export function acos(a: number): number;
export function atan(a: number): number;
export function to_radians(deg: number): number;
export function to_degrees(r: number): number;
export function exp(a: number): number;
export function log(a: number): number;
export function log10(a: number): number;
export function sqrt(a: number): number;
export function cbrt(a: number): number;
export function fabs(x: number): number;
export function ilogb(hx: number, lx: number): number;
export function setup_hl(i: number, h: number, l: number): [number, number];
export function IEEE_fmod(x: number, y: number): number;
export function IEEE_remainder(dividend: number, divisor: number): number;
/** Throws for nil. */
export function ceil(a: number): number;
/** Throws for nil. */
export function floor(a: number): number;
export function copy_sign(magnitude: number, sign: number): number;
export function rint(a: number): number;
export function atan2(y: number, x: number): number;
export function pow(a: number, b: number): number;
/** NaN rounds to 0 and an infinity to the largest safe integer of its sign. */
export function round(a: number): number;
export function random(): number;
/** Throws when the result is not a safe integer. */
export function add_exact(x: number, y: number): number;
/** Throws when the result is not a safe integer. */
export function subtract_exact(x: number, y: number): number;
/** Throws when the result is not a safe integer. */
export function multiply_exact(x: number, y: number): number;
/** Throws when the result is not a safe integer. */
export function increment_exact(a: number): number;
/** Throws when the result is not a safe integer. */
export function decrement_exact(a: number): number;
/** Throws when the result is not a safe integer. */
export function negate_exact(a: number): number;
export function xor(a: boolean, b: boolean): boolean;
/** Throws unless both arguments are safe integers. */
export function floor_div(x: number, y: number): number;
/** Throws unless both arguments are safe integers. */
export function floor_mod(x: number, y: number): number;
export function get_exponent(d: number): number;
export function hi_lo__GT_double(h: number, l: number): number;
export function power_of_two(n: number): number;
export function ulp(d: number): number;
export function signum(d: number): number;
export function sinh(x: number): number;
export function cosh(x: number): number;
export function tanh(x: number): number;
export function hypot(x: number, y: number): number;
export function expm1(x: number): number;
export function log1p(x: number): number;
export function add64(hx: number, lx: number, hy: number, ly: number): [number, number];
export function next_after(start: number, direction: number): number;
export function next_up(d: number): number;
export function next_down(d: number): number;
export function scalb(d: number, scaleFactor: number): number;
