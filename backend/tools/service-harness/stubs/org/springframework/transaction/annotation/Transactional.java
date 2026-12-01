package org.springframework.transaction.annotation;
public @interface Transactional { String value() default ""; String transactionManager() default ""; boolean readOnly() default false; Propagation propagation() default Propagation.REQUIRED; }
