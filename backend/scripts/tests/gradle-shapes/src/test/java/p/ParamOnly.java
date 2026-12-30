package p;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
class ParamOnly { @ParameterizedTest @ValueSource(ints = {1, 2, 3}) void q(int i) {} }
