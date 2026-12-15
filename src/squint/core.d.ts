// POC: types for a few core functions.
export function get<T, K extends keyof NonNullable<T>>(m: T, k: K): NonNullable<T>[K];
export function get(m: any, k: any, notFound: any): any;
export function truth_<T>(x: T): x is Exclude<T, null | undefined | false>;
export function str(...xs: any[]): string;
