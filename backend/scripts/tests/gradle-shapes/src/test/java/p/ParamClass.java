package p;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedClass;
import org.junit.jupiter.params.Parameter;
import org.junit.jupiter.params.provider.ValueSource;
@ParameterizedClass @ValueSource(ints = {1, 2})
class ParamClass { @Parameter int v; @Test void t() {} }
