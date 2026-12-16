package com.monindo.protocol.ethip.server;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

import com.monindo.protocol.ethip.kb.Requirement;
import java.time.Duration;
import org.junit.jupiter.api.Test;
class ServerLimitsTest {

    private static ServerLimits of(int[] v, Duration idle, Duration partial) {
        return new ServerLimits(v[0], v[1], v[2], v[3], v[4], v[5], v[6], v[7], idle, partial, v[8],
                Duration.ofMillis(5), v[9]);
    }

    @Test
    @Requirement("SEC-RES-001")
    void defaultsAreTheApprovedBounds() {
        assertThat(ServerLimits.defaults()).isEqualTo(
                of(new int[] {64, 8, 32, 1, 128, 8192, 20, 5, 16, 1400}, Duration.ofSeconds(120), Duration.ofSeconds(10)));
    }

    @Test
    @Requirement("SEC-RES-001")
    void everyBoundMustBePositive() {
        Duration t = Duration.ofSeconds(1);
        for (int i = 0; i < 10; i++) {
            int[] v = {1, 1, 1, 1, 1, 1, 1, 1, 1, 1};
            v[i] = 0;
            assertThatIllegalArgumentException().isThrownBy(() -> of(v, t, t));
        }
        int[] ones = {1, 1, 1, 1, 1, 1, 1, 1, 1, 1};
        assertThatIllegalArgumentException().isThrownBy(() -> of(ones, Duration.ZERO, t));
        assertThatIllegalArgumentException().isThrownBy(() -> of(ones, t, Duration.ofSeconds(-1)));
        assertThatIllegalArgumentException()
                .isThrownBy(() -> new ServerLimits(1, 1, 1, 1, 1, 1, 1, 1, t, t, 1, Duration.ZERO, 1));
    }

    @Test
    @Requirement("SEC-PKT-001")
    void theMessageSizeHasAHardCeiling() {
        Duration t = Duration.ofSeconds(1);
        int[] top = {1, 1, 1, 1, 1, ServerLimits.MAX_ENCAPSULATION_DATA_OCTETS, 1, 1, 1, 1};
        assertThat(of(top, t, t).encapsulationDataOctets()).isEqualTo(65_511);
        top[5]++;
        assertThatIllegalArgumentException().isThrownBy(() -> of(top, t, t));
    }
}
