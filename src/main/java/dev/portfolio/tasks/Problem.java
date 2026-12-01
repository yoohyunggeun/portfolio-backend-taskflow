package dev.portfolio.tasks;
final class Problem extends RuntimeException {
    final int status;final String code;
    Problem(int status,String code){super(code,null,false,false);this.status=status;this.code=code;}
    static Problem bad(){return new Problem(400,"invalid_input");}
}
