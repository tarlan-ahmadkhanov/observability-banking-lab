package az.tarlan.observability_banking_lab.config;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

class AppFaultsConfigTests {

	private static final long MIB = 1024 * 1024;

	@Test
	void memoryIsLimitedByCapAndByHeap() {
		assertThat(AppFaultsConfig.checkMemory(256, 512 * MIB)).isEqualTo(256);
		assertThatIllegalArgumentException().isThrownBy(() -> AppFaultsConfig.checkMemory(257, 4096 * MIB));
		// Куче должно остаться 128 МиБ
		assertThatIllegalArgumentException().isThrownBy(() -> AppFaultsConfig.checkMemory(129, 256 * MIB));
		assertThat(AppFaultsConfig.checkMemory(0, 64 * MIB)).isZero();
	}

	@Test
	void cpuTimeIsLimited() {
		assertThatIllegalArgumentException().isThrownBy(() -> new AppFaultsConfig(0, 1001, 0));
		assertThatIllegalArgumentException().isThrownBy(() -> new AppFaultsConfig(0, -1, 0));
	}

}
