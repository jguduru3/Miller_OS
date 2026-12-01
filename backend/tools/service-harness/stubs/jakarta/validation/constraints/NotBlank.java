package jakarta.validation.constraints;
public @interface NotBlank { int max() default Integer.MAX_VALUE; int min() default 0; }
