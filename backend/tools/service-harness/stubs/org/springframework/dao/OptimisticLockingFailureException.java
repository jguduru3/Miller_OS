package org.springframework.dao;
public class OptimisticLockingFailureException extends RuntimeException { private static final long serialVersionUID = 1L; public OptimisticLockingFailureException(String m) { super(m); } }
