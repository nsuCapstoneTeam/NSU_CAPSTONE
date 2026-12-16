package p;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
public abstract class AbstractParentWithNested { @Nested class Inner { @Test void inheritedNested() {} } }
