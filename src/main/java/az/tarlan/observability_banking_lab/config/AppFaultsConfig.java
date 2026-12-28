package az.tarlan.observability_banking_lab.config;

import java.lang.management.ManagementFactory;
import java.lang.management.ThreadMXBean;
import java.util.ArrayList;
import java.util.List;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.HandlerInterceptor;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

/**
 * Искусственные неисправности самого приложения, по умолчанию выключены:
 * <ul>
 * <li>{@code app.faults.app-delay-ms} — поток запроса ждёт;</li>
 * <li>{@code app.faults.app-cpu-ms} — поток запроса тратит столько миллисекунд процессорного времени;</li>
 * <li>{@code app.faults.app-memory-mb} — столько МиБ кучи занято всё время работы.</li>
 * </ul>
 * Задержка и вычисления выполняются до вызова контроллера, то есть без транзакции и без соединения с базой.
 */
@Configuration
class AppFaultsConfig implements WebMvcConfigurer {

	private static final Logger log = LoggerFactory.getLogger(AppFaultsConfig.class);

	static final int MAX_CPU_MS = 1_000;

	static final int MAX_MEMORY_MB = 256;

	/** Сколько кучи обязательно остаётся приложению: при нехватке памяти JVM завершается. */
	private static final int HEAP_RESERVE_MB = 128;

	/** Мелкие блоки: крупные G1 размещает отдельно и тратит на них больше, чем запрошено. */
	private static final int CHUNK = 64 * 1024;

	private final ThreadMXBean threads = ManagementFactory.getThreadMXBean();

	private final int delayMs;

	private final int cpuMs;

	private final List<byte[]> retained = new ArrayList<>();

	AppFaultsConfig(@Value("${app.faults.app-delay-ms:0}") int delayMs,
			@Value("${app.faults.app-cpu-ms:0}") int cpuMs,
			@Value("${app.faults.app-memory-mb:0}") int memoryMb) {
		this.delayMs = FaultInjector.checkDelay("app.faults.app-delay-ms", delayMs);
		if (cpuMs < 0 || cpuMs > MAX_CPU_MS) {
			throw new IllegalArgumentException("app.faults.app-cpu-ms должен быть от 0 до " + MAX_CPU_MS + ": " + cpuMs);
		}
		this.cpuMs = cpuMs;
		if (cpuMs > 0) {
			log.warn("Включены искусственные вычисления: {} мс CPU на запрос", cpuMs);
		}
		retain(checkMemory(memoryMb, Runtime.getRuntime().maxMemory()));
	}

	static int checkMemory(int memoryMb, long maxHeapBytes) {
		long allowed = Math.min(MAX_MEMORY_MB, maxHeapBytes / (1024 * 1024) - HEAP_RESERVE_MB);
		if (memoryMb < 0 || memoryMb > Math.max(allowed, 0)) {
			throw new IllegalArgumentException(
					"app.faults.app-memory-mb должен быть от 0 до " + Math.max(allowed, 0) + ": " + memoryMb);
		}
		return memoryMb;
	}

	private void retain(int memoryMb) {
		for (long i = 0; i < memoryMb * 1024L * 1024L / CHUNK; i++) {
			retained.add(new byte[CHUNK]);
		}
		if (memoryMb > 0) {
			log.warn("Искусственно занято памяти: {} МиБ", memoryMb);
		}
	}

	/** Крутит вычисления, пока поток не израсходует заданное процессорное время. */
	private void burnCpu() {
		long deadline = threads.getCurrentThreadCpuTime() + cpuMs * 1_000_000L;
		while (threads.getCurrentThreadCpuTime() < deadline) {
			Thread.onSpinWait();
		}
	}

	@Override
	public void addInterceptors(InterceptorRegistry registry) {
		if (delayMs == 0 && cpuMs == 0) {
			return;
		}
		registry.addInterceptor(new HandlerInterceptor() {
			@Override
			public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler)
					throws InterruptedException {
				if (delayMs > 0) {
					Thread.sleep(delayMs);
				}
				if (cpuMs > 0) {
					burnCpu();
				}
				return true;
			}
		}).addPathPatterns("/api/**");
	}

}
