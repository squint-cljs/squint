# ts-types

Type check squint output with TypeScript, from `:ts/type` metadata.

```sh
../../node_cli.js compile --source-map demo.cljs
node check.mjs
```

```
demo.cljs(8,1): error TS2322: Type 'number' is not assignable to type 'string'.
```
