package org.slf4j;

public final class LoggerFactory {
    private static final Logger NOP = new Logger() {
 public void trace(String m){} public void trace(String m,Object a){} public void trace(String m,Object a,Object b){} public void trace(String m,Object... a){}
 public void debug(String m){} public void debug(String m,Object a){} public void debug(String m,Object a,Object b){} public void debug(String m,Object... a){}
 public void info(String m){} public void info(String m,Object a){} public void info(String m,Object a,Object b){} public void info(String m,Object... a){}
 public void warn(String m){} public void warn(String m,Object a){} public void warn(String m,Object a,Object b){} public void warn(String m,Object... a){}
 public void error(String m){} public void error(String m,Object a){} public void error(String m,Object a,Object b){} public void error(String m,Object... a){}
 public void error(String m,Throwable t){} public void warn(String m,Throwable t){}
 public boolean isDebugEnabled(){return false;} public boolean isTraceEnabled(){return false;}
    };
    public static Logger getLogger(Class<?> c) { return NOP; }
    public static Logger getLogger(String n) { return NOP; }
}
