package org.slf4j;

/** Registrador vacío: sustituye a slf4j para no depender de él ni registrar nada. */
public interface Logger {
    void trace(String m);
    void trace(String m, Object a);
    void trace(String m, Object a, Object b);
    void trace(String m, Object... a);
    void debug(String m);
    void debug(String m, Object a);
    void debug(String m, Object a, Object b);
    void debug(String m, Object... a);
    void info(String m);
    void info(String m, Object a);
    void info(String m, Object a, Object b);
    void info(String m, Object... a);
    void warn(String m);
    void warn(String m, Object a);
    void warn(String m, Object a, Object b);
    void warn(String m, Object... a);
    void error(String m);
    void error(String m, Object a);
    void error(String m, Object a, Object b);
    void error(String m, Object... a);
    void error(String m, Throwable t);
    void warn(String m, Throwable t);
    boolean isDebugEnabled();
    boolean isTraceEnabled();
}
