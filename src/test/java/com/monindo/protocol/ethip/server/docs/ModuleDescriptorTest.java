package com.monindo.protocol.ethip.server.docs;

import com.monindo.protocol.ethip.docs.ModuleChecks;
import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;
/** The JPMS boundary of ethip-server. */
class ModuleDescriptorTest {

    @Test
    void onlyTheApiIsExported() throws IOException {
        var d = ModuleChecks.descriptor("com.monindo.protocol.ethip.server");
        assertThat(ModuleChecks.exports(d)).isEqualTo(Map.of("com.monindo.protocol.ethip.server", Set.of(),
                "com.monindo.protocol.ethip.server.logix", Set.of()));
        ModuleChecks.closedAndPackagesComplete(d, Set.of("java.base", "com.monindo.protocol.ethip.common"));
    }
}
