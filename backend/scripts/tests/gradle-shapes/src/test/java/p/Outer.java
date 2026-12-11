package p;

import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

public class Outer {
    static class Base {
        @Nested
        class Checks {
            @Test
            void c() {}
        }
    }

    @Nested
    class Variant extends Base {}
}
