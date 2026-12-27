package az.tarlan.observability_banking_lab.config;

import java.io.IOException;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;
import org.springframework.web.servlet.HandlerMapping;

/**
 * Одна запись на запрос. Пишется шаблон пути, а не сам путь: по нему можно группировать,
 * и в эту запись не попадают ID и параметры запроса.
 */
@Component
// Сразу после RequestIdFilter, чтобы в записи уже был requestId
@Order(Ordered.HIGHEST_PRECEDENCE + 1)
class RequestLogFilter extends OncePerRequestFilter {

	private static final Logger log = LoggerFactory.getLogger(RequestLogFilter.class);

	@Override
	protected boolean shouldNotFilter(HttpServletRequest request) {
		return request.getRequestURI().startsWith(request.getContextPath() + "/actuator");
	}

	@Override
	protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
			throws ServletException, IOException {
		long started = System.nanoTime();
		boolean completed = false;
		try {
			chain.doFilter(request, response);
			completed = true;
		}
		finally {
			Object route = request.getAttribute(HandlerMapping.BEST_MATCHING_PATTERN_ATTRIBUTE);
			// Если исключение прошло насквозь, статус в ответе ещё не выставлен
			int status = completed ? response.getStatus() : HttpServletResponse.SC_INTERNAL_SERVER_ERROR;
			log.atInfo()
					.addKeyValue("method", request.getMethod())
					.addKeyValue("route", route != null ? route.toString() : "UNKNOWN")
					.addKeyValue("status", status)
					.addKeyValue("durationMs", (System.nanoTime() - started) / 1_000_000.0)
					.log("Запрос обработан");
		}
	}

}
