package p;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
class NestedOnly { @Nested class Inner { @Test void n() {} } }
