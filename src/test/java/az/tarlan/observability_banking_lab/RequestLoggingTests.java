package az.tarlan.observability_banking_lab;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.doThrow;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.stream.Collectors;

import az.tarlan.observability_banking_lab.transaction.TransactionRepository;
import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.AppenderBase;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;

@SpringBootTest
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration.class)
class RequestLoggingTests {

	@Autowired
	MockMvc mockMvc;

	@Autowired
	JdbcClient jdbc;

	@MockitoSpyBean
	TransactionRepository transactions;

	private final List<ILoggingEvent> events = new CopyOnWriteArrayList<>();

	private final Logger logger = (Logger) LoggerFactory.getLogger("az.tarlan.observability_banking_lab");

	private final AppenderBase<ILoggingEvent> appender = new AppenderBase<>() {
		@Override
		protected void append(ILoggingEvent event) {
			// Иначе MDC читался бы уже после его очистки фильтром
			event.prepareForDeferredProcessing();
			events.add(event);
		}
	};

	@BeforeEach
	void capture() {
		appender.start();
		logger.addAppender(appender);
	}

	@AfterEach
	void release() {
		logger.detachAppender(appender);
	}

	@Test
	void completedPaymentIsFoundByRequestId() throws Exception {
		long source = createAccount("987.65");
		long destination = createAccount("0.00");
		String key = UUID.randomUUID().toString();

		pay("ok-1", key, source, destination, "123.45");

		var payment = event("Платёж выполнен");
		assertThat(payment.getLevel()).isEqualTo(Level.INFO);
		assertThat(fields(payment)).containsKeys("paymentId").containsEntry("sourceAccountId", source);
		assertThat(fields(event("Запрос обработан")))
				.containsEntry("method", "POST")
				.containsEntry("route", "/api/v1/payments")
				.containsEntry("status", 201)
				.containsKey("durationMs");
		assertThat(events).allSatisfy(e -> assertThat(e.getMDCPropertyMap()).containsEntry("requestId", "ok-1"));
		assertNothingForbidden(key, "987.65", "864.20", "123.45");
	}

	@Test
	void rejectedPaymentIsLoggedWithReason() throws Exception {
		long source = createAccount("5.00");
		long destination = createAccount("0.00");
		String key = UUID.randomUUID().toString();

		pay("rejected-1", key, source, destination, "77.77");

		var rejection = event("Платёж отклонён");
		assertThat(rejection.getLevel()).isEqualTo(Level.WARN);
		assertThat(fields(rejection)).containsEntry("reason", "insufficient_funds");
		assertThat(rejection.getMDCPropertyMap()).containsEntry("requestId", "rejected-1");
		assertNothingForbidden(key, "5.00", "77.77");
	}

	@Test
	void unexpectedErrorIsLoggedWithStackTrace() throws Exception {
		long source = createAccount("10.00");
		long destination = createAccount("0.00");
		doThrow(new IllegalStateException("сбой для теста"))
				.when(transactions).recordPayment(any(), anyLong(), anyLong(), any());

		int status = pay("boom-1", UUID.randomUUID().toString(), source, destination, "1.00");

		assertThat(status).isEqualTo(500);
		var error = event("Непредвиденная ошибка");
		assertThat(error.getLevel()).isEqualTo(Level.ERROR);
		assertThat(error.getThrowableProxy().getMessage()).isEqualTo("сбой для теста");
		assertThat(error.getMDCPropertyMap()).containsEntry("requestId", "boom-1");
		assertThat(fields(event("Платёж не выполнен"))).containsEntry("reason", "error");
		assertThat(fields(event("Запрос обработан"))).containsEntry("status", 500);
	}

	@Test
	void requestLogUsesRouteTemplateAndSkipsActuator() throws Exception {
		mockMvc.perform(get("/actuator/health"));
		assertThat(events).isEmpty();

		mockMvc.perform(get("/api/v1/accounts/999999999"));

		assertThat(fields(event("Запрос обработан")))
				.containsEntry("route", "/api/v1/accounts/{id}")
				.containsEntry("status", 404);
	}

	private ILoggingEvent event(String message) {
		return events.stream().filter(e -> e.getFormattedMessage().equals(message)).findFirst()
				.orElseThrow(() -> new AssertionError("нет записи: " + message));
	}

	private static Map<String, Object> fields(ILoggingEvent event) {
		return event.getKeyValuePairs().stream().collect(Collectors.toMap(pair -> pair.key, pair -> pair.value));
	}

	private void assertNothingForbidden(String... values) {
		String everything = events.stream()
				.map(e -> e.getFormattedMessage() + " " + e.getKeyValuePairs())
				.collect(Collectors.joining("\n"));
		for (String value : values) {
			assertThat(everything).doesNotContain(value);
		}
	}

	private int pay(String requestId, String key, long source, long destination, String amount) throws Exception {
		return mockMvc.perform(post("/api/v1/payments")
				.header("X-Request-ID", requestId)
				.header("Idempotency-Key", key)
				.contentType(MediaType.APPLICATION_JSON)
				.content("""
						{"sourceAccountId": %d, "destinationAccountId": %d, "amount": %s, "currency": "EUR"}"""
						.formatted(source, destination, amount)))
				.andReturn().getResponse().getStatus();
	}

	private long createAccount(String balance) {
		return jdbc.sql("INSERT INTO accounts (balance) VALUES (CAST(? AS NUMERIC)) RETURNING id")
				.param(balance).query(Long.class).single();
	}

}
