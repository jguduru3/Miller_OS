package jakarta.validation.constraints;
public @interface PositiveOrZero { int max() default Integer.MAX_VALUE; int min() default 0; }
