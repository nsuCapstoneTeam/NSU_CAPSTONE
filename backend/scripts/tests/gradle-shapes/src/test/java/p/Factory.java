package p;

import static org.junit.jupiter.api.DynamicContainer.dynamicContainer;
import static org.junit.jupiter.api.DynamicTest.dynamicTest;

import java.net.URI;
import java.util.stream.Stream;
import org.junit.jupiter.api.DynamicNode;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestFactory;

public class Factory {
    @Test
    void own() {}

    @TestFactory
    Stream<DynamicNode> dyn() {
        URI other = URI.create("class:p.Other");
        return Stream.of(dynamicContainer("c", other, Stream.of(dynamicTest("d", other, () -> {}))));
    }
}
