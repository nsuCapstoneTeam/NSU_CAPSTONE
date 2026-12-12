package p;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
public class ConcreteParent { @Test void a() {} @Nested class In { @Test void b() {} } }
