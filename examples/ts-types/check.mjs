// Runs tsc and prints each error at its .cljs position.
import { spawnSync } from 'node:child_process';
import { readFileSync, existsSync } from 'node:fs';
import { SourceMap } from 'node:module';

const tsc = spawnSync('npx', ['--no-install', 'tsc', '-p', '.', '--pretty', 'false'], { encoding: 'utf8' });
if (!/error TS|^$/.test(tsc.stdout) || tsc.status > 2) {
  console.error('tsc failed:', tsc.stdout || tsc.stderr);
  process.exit(2);
}
const out = tsc.stdout;
const maps = {};
let errors = 0;
for (const line of out.split('\n')) {
  const m = line.match(/^(.+?)\((\d+),(\d+)\): (.*)$/);
  if (!m) continue;
  errors++;
  const [, file, l, c, msg] = m;
  const mapFile = file + '.map';
  if (!existsSync(mapFile)) { console.log(line); continue; }
  maps[file] ??= new SourceMap(JSON.parse(readFileSync(mapFile, 'utf8')));
  const e = maps[file].findEntry(l - 1, c - 1);
  console.log(e.originalSource
    ? `${e.originalSource.replace(/^.*\//, '')}(${e.originalLine + 1},${e.originalColumn + 1}): ${msg}`
    : line);
}
process.exit(errors ? 1 : 0);
