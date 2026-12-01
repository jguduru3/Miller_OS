package org.springframework.http;
public class ProblemDetail {
  private final HttpStatus status; private final String detail; private String title;
  private ProblemDetail(HttpStatus s, String d) { status = s; detail = d; }
  public static ProblemDetail forStatusAndDetail(HttpStatus s, String d) { return new ProblemDetail(s, d); }
  public void setTitle(String t) { title = t; }
  public String getTitle() { return title; } public String getDetail() { return detail; } public HttpStatus getStatus() { return status; }
}
