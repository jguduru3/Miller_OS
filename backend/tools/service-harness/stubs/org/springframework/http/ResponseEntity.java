package org.springframework.http;
public class ResponseEntity<T> {
  private final T body; private ResponseEntity(T b) { body = b; }
  public T getBody() { return body; }
  public static Builder ok() { return new Builder(); }
  public static class Builder { public Builder header(String n, String... v) { return this; } public <T> ResponseEntity<T> body(T b) { return new ResponseEntity<>(b); } }
}
