package jakarta.validation.constraints;
public @interface Positive { int max() default Integer.MAX_VALUE; int min() default 0; }
