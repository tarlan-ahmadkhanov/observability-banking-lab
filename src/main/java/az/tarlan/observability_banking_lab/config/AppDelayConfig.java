package az.tarlan.observability_banking_lab.config;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.HandlerInterceptor;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

/**
 * Искусственная задержка приложения ({@code app.faults.app-delay-ms}): поток запроса ждёт
 * до вызова контроллера, то есть без транзакции и без соединения с базой.
 */
@Configuration
class AppDelayConfig implements WebMvcConfigurer {

	private final int delayMs;

	AppDelayConfig(@Value("${app.faults.app-delay-ms:0}") int delayMs) {
		this.delayMs = FaultInjector.checkDelay("app.faults.app-delay-ms", delayMs);
	}

	@Override
	public void addInterceptors(InterceptorRegistry registry) {
		if (delayMs == 0) {
			return;
		}
		registry.addInterceptor(new HandlerInterceptor() {
			@Override
			public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler)
					throws InterruptedException {
				Thread.sleep(delayMs);
				return true;
			}
		}).addPathPatterns("/api/**");
	}

}
