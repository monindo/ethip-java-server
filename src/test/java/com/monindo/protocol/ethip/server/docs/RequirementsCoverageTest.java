package com.monindo.protocol.ethip.server.docs;

import com.monindo.protocol.ethip.docs.RequirementsCoverage;
import org.junit.jupiter.api.Test;

/** Traceability of ethip-server (see {@link RequirementsCoverage}). */
class RequirementsCoverageTest {

    @Test
    void traceabilityIsConsistentAndTheMatrixIsCurrent() throws Exception {
        RequirementsCoverage.check();
    }
}
