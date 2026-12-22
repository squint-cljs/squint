// Type expectations for src/squint/string.d.ts. Run: npx tsc -p test/ts
import * as str from '../../src/squint/string.js';

const joined: string = str.join(', ', [1, null, 'a']);
const joinedNoSep: string = str.join(new Set(['a']));
const joinedNil: string = str.join(', ', null);
const parts: string[] = str.split('a,b', /,/, 2);
const swapped: string = str.replace('abc', /b/, (m) => m + m);
const blank: boolean = str.blank_QMARK_(null);
// @ts-expect-error index-of returns nil when absent
const index: number = str.index_of('abc', 'x');
// @ts-expect-error trim throws on nil
str.trim(null);
// @ts-expect-error join takes the separator first
str.join(['a'], ', ');
