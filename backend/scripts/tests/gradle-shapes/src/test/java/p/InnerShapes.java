package p;
import org.junit.jupiter.api.Test;
public class InnerShapes {
    @Test void outer() {}
    class InnerNoNested { @Test void inner() {} }
    private static class PrivateStatic { @Test void ps() {} }
    static class StaticNested { @Test void sn() {} }
}
