/** True when A and B are the same type. */
type Equal<A, B> = (<T>() => T extends A ? 1 : 2) extends <T>() => T extends B ? 1 : 2 ? true : false;

/** A value of the type that a tag on the call casts it to: ^number (type) is a number. */
export function type(): never;

/** Type-checks only when expected and actual have the same type. */
export function same<E, A>(expected: E, actual: A & (Equal<E, A> extends true ? unknown : never)): void;
