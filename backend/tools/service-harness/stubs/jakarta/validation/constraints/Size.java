package jakarta.validation.constraints;
public @interface Size { int max() default Integer.MAX_VALUE; int min() default 0; }
