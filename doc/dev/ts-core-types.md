# TypeScript types for core.js

Plan for `src/squint/core.d.ts`. Branch `ts-type-poc`.

core.js has 414 exports. 66 are protocol objects and their method keys.

| Group | Count | Signature shape |
|---|---|---|
| Type guards | 49 | `(x: unknown) => x is T`, narrows in `if`/`when`/`cond` |
| Plain predicates | 24 | `(...) => boolean` |
| Fixed types, no generics | 69 | numbers, strings, parsing, printing |
| Lookup by key | 10 | `keyof` generics: the key picks the value type |
| Update by key | 10 | mapped types: the result type follows the keys changed |
| Seq, element type kept | 54 | `<T>(xs: Iterable<T>) => T \| Iterable<T> \| T[]` |
| Seq, element type changes | 20 | `<T, R>(f: (x: T) => R, xs: Iterable<T>) => Iterable<R>`, variadic over several colls |
| Function combinators | 12 | generic over parameter and return types |
| Constructors | 37 | build a collection of T |
| References | 19 | atom, volatile, delay: `Atom<T>` |
| Transients | 9 | same types as their persistent counterparts |
| Metadata | 3 | `<T>(x: T, m: object) => T` |
| Protocols and compiler helpers | 32 | symbol-keyed protocol objects and emitted helpers, mostly `any` |
| Protocols | 66 | `unique symbol` keys |

## Hard cases

- `get`, `get_in`, `assoc`, `update` and `assoc_in` over objects, arrays, Maps and records: one overload per collection kind.
- Seq fns return arrays or lazy iterables depending on input: type the result as `Iterable<T>`.
- Transducer arities: `(map f)` returns a transducer, `(map f xs)` a seq.
- Variadic fns over several colls: `map`, `mapv`, `mapcat`, `interleave`, `concat`, `merge`.
- `comp`, `partial` and `juxt` need overloads per arity.
- Keywords are strings, so a key type is a string literal type.

## Type guards

`any_QMARK_` `array_QMARK_` `associative_QMARK_` `boolean_QMARK_` `char_QMARK_` `coll_QMARK_` `counted_QMARK_` `double_QMARK_` `false_QMARK_` `float_QMARK_` `fn_QMARK_` `ident_QMARK_` `ifn_QMARK_` `inst_QMARK_` `int_QMARK_` `integer_QMARK_` `keyword_QMARK_` `list_QMARK_` `map_QMARK_` `map_entry_QMARK_` `nat_int_QMARK_` `neg_int_QMARK_` `nil_QMARK_` `number_QMARK_` `object_QMARK_` `pos_int_QMARK_` `qualified_ident_QMARK_` `qualified_keyword_QMARK_` `qualified_symbol_QMARK_` `record_QMARK_` `reduced_QMARK_` `regexp_QMARK_` `reversible_QMARK_` `seq_QMARK_` `seqable_QMARK_` `sequential_QMARK_` `set_QMARK_` `simple_ident_QMARK_` `simple_keyword_QMARK_` `simple_symbol_QMARK_` `some_QMARK_` `sorted_QMARK_` `string_QMARK_` `symbol_QMARK_` `true_QMARK_` `truth_` `uuid_QMARK_` `var_QMARK_` `vector_QMARK_`

## Plain predicates

`NaN_QMARK_` `_EQ_` `_GT_` `_GT__EQ_` `_LT_` `_LT__EQ_` `contains_QMARK_` `distinct_QMARK_` `empty_QMARK_` `equiv` `even_QMARK_` `every_QMARK_` `identical_QMARK_` `keyword_identical_QMARK_` `neg_QMARK_` `not` `not_EQ_` `not_any_QMARK_` `not_every_QMARK_` `odd_QMARK_` `pos_QMARK_` `realized_QMARK_` `satisfies_QMARK_` `zero_QMARK_`

## Fixed types, no generics

`ExceptionInfo` `UUID` `_PLUS_` `_SLASH_` `_STAR_` `_STAR_print_err_fn_STAR_` `_STAR_print_fn_STAR_` `_STAR_print_newline_STAR_` `abs` `boolean$` `bounded_count` `byte$` `char$` `compare` `count` `dec` `double$` `ex_cause` `ex_data` `ex_info` `ex_message` `float$` `hash` `hash_ordered_coll` `hash_unordered_coll` `inc` `js_keys` `keyword` `long$` `max` `min` `mod` `name` `namespace` `num` `parse_boolean` `parse_double` `parse_long` `parse_uuid` `pr` `pr_str` `print` `print_str` `println` `println_str` `prn` `prn_str` `quot` `rand` `rand_int` `random_uuid` `re_find` `re_matches` `re_pattern` `re_seq` `rem` `short$` `str` `subs` `symbol` `system_time` `type` `unchecked_add_int` `unchecked_dec_int` `unchecked_inc_int` `unchecked_int` `uuid` `warn_on_lazy_reusage_BANG_` `write_all`

## Lookup by key

`find` `get` `get_in` `key` `keys` `req_BANG_` `select_keys` `some_vals` `val` `vals`

## Update by key

`assoc` `assoc_in` `dissoc` `merge` `merge_with` `update` `update_in` `update_keys` `update_vals` `zipmap`

## Seq, element type kept

`butlast` `cycle` `dedupe` `disj` `distinct` `doall` `dorun` `drop` `drop_last` `drop_while` `ffirst` `filter` `filterv` `first` `flatten` `fnext` `last` `max_key` `min_key` `next` `nfirst` `nnext` `not_empty` `nth` `nthnext` `nthrest` `partition` `partition_all` `partition_by` `partitionv` `partitionv_all` `peek` `pop` `rand_nth` `random_sample` `remove` `rest` `reverse` `rseq` `run_BANG_` `second` `seq` `shuffle` `some` `sort` `sort_by` `split_at` `split_with` `subseq` `subvec` `take` `take_last` `take_nth` `take_while`

## Seq, element type changes

`cat` `concat` `eduction` `frequencies` `group_by` `interleave` `interpose` `into` `keep` `keep_indexed` `map` `map_indexed` `mapcat` `mapv` `reduce` `reduce_kv` `reductions` `replace` `transduce` `tree_seq`

## Function combinators

`apply` `comp` `complement` `constantly` `every_pred` `fnil` `identity` `juxt` `memoize` `partial` `some_fn` `trampoline`

## Constructors

`Cons` `LazySeq` `aclone` `alength` `array` `array_map` `aset` `clj__GT_js` `conj` `cons` `double_array` `empty` `es6_iterator` `float_array` `hash_map` `hash_set` `int_array` `into_array` `iterable` `iterate` `js_obj` `lazy` `list` `list_STAR_` `long_array` `object_array` `range` `repeat` `repeatedly` `set` `sorted_map` `sorted_map_by` `sorted_set` `sorted_set_by` `to_array` `vec` `vector`

## References

`Atom` `Delay` `add_watch` `atom` `compare_and_set_BANG_` `deref` `ensure_reduced` `force` `get_validator` `reduced` `remove_watch` `reset_BANG_` `reset_vals_BANG_` `set_validator_BANG_` `swap_BANG_` `swap_vals_BANG_` `unreduced` `volatile_BANG_` `vreset_BANG_`

## Transients

`assoc_BANG_` `assoc_in_BANG_` `conj_BANG_` `disj_BANG_` `dissoc_BANG_` `persistent_BANG_` `pop_BANG_` `transient$` `update_BANG_`

## Metadata

`meta` `vary_meta` `with_meta`

## Protocols and compiler helpers

`PROTOCOL_SENTINEL` `_` `__protocol_satisfies` `__toFn` `_add_watch` `_as_transient` `_assoc` `_assoc_BANG_` `_conj` `_conj_BANG_` `_contains_key_QMARK_` `_count` `_deref` `_disjoin` `_disjoin_BANG_` `_dissoc` `_dissoc_BANG_` `_empty` `_equiv` `_iterator` `_kv_reduce` `_lookup` `_notify_watches` `_persistent_BANG_` `_remove_watch` `_reset_BANG_` `_seq` `_swap_BANG_` `_write` `missing_protocol` `seq_to_map_for_destructuring` `t`

## Protocols

`IAssociative` `IAssociative__assoc` `IAssociative__contains_key_QMARK_` `IAtom` `ICollection` `ICollection__conj` `ICounted` `ICounted__count` `IDeref` `IDeref__deref` `IEditableCollection` `IEditableCollection__as_transient` `IEmptyableCollection` `IEmptyableCollection__empty` `IEncodeJS` `IEncodeJS__clj__GT_js` `IEquiv` `IEquiv__equiv` `IHash` `IHash__hash` `IIndexed` `IIndexed__nth` `IIterable` `IIterable__iterator` `IKVReduce` `IKVReduce__kv_reduce` `ILookup` `ILookup__lookup` `IMap` `IMap__dissoc` `IMeta` `IMeta__meta` `IPrintWithWriter` `IPrintWithWriter__pr_writer` `IRecord` `IReset` `IReset__reset_BANG_` `ISeqable` `ISeqable__seq` `ISet` `ISet__disjoin` `IStack` `IStack__peek` `IStack__pop` `ISwap` `ISwap__swap_BANG_` `ITransientAssociative` `ITransientAssociative__assoc_BANG_` `ITransientCollection` `ITransientCollection__conj_BANG_` `ITransientCollection__persistent_BANG_` `ITransientMap` `ITransientMap__dissoc_BANG_` `ITransientSet` `ITransientSet__disjoin_BANG_` `ITransientVector` `ITransientVector__pop_BANG_` `IVector` `IWatchable` `IWatchable__add_watch` `IWatchable__notify_watches` `IWatchable__remove_watch` `IWithMeta` `IWithMeta__with_meta` `IWriter` `IWriter__write`
