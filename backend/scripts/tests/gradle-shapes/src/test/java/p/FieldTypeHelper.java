package p;
import org.junit.jupiter.api.Test;
public class FieldTypeHelper {
    Test marker;
    static boolean has(java.lang.reflect.Method m) { Test local = m.getAnnotation(Test.class); return local != null; }
}
