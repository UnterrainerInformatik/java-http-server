package info.unterrainer.commons.httpserver;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.OutputStream;
import java.math.BigInteger;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpResponse.BodyHandlers;
import java.nio.charset.StandardCharsets;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.Signature;
import java.security.interfaces.RSAPublicKey;
import java.util.Base64;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import info.unterrainer.commons.httpserver.accessmanager.RoleBuilder;
import info.unterrainer.commons.httpserver.accessmanager.TokenlessAccessInterceptor;
import info.unterrainer.commons.httpserver.enums.Attribute;
import info.unterrainer.commons.httpserver.exceptions.ForbiddenException;

/**
 * End-to-end verification of the {@link TokenlessAccessInterceptor} against a real, running server.
 * <p>
 * Needs no database and no Keycloak: a stub serves the JWKS of a key pair generated here, and the tests sign their
 * own tokens with it. Server and stub bind free loopback ports, passed in through the system-property fallback of
 * {@link HttpServerConfiguration} under the prefix {@value #PREFIX}.
 */
public class TokenlessAccessE2ETests {

	private static final String PREFIX = "TOKENLESS_E2E_";
	private static final String CLIENT = "test-client";
	private static final String ROLE = "writer";
	private static final String CALLER_ATTRIBUTE = "tokenless_e2e_caller";

	private static com.sun.net.httpserver.HttpServer jwksServer;
	private static HttpServer server;
	private static KeyPair keyPair;
	private static int port;
	private static final HttpClient client = HttpClient.newHttpClient();

	private static final AtomicReference<TokenlessAccessInterceptor> hook = new AtomicReference<>();
	private static final AtomicInteger hookCalls = new AtomicInteger();
	private static final AtomicBoolean handlerRan = new AtomicBoolean();
	private static final AtomicReference<String> callerSeenByHandler = new AtomicReference<>();
	private static final AtomicReference<String> rejectionReason = new AtomicReference<>();

	@BeforeAll
	public static void startServers() throws Exception {
		KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
		generator.initialize(2048);
		keyPair = generator.generateKeyPair();

		jwksServer = com.sun.net.httpserver.HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
		jwksServer.createContext("/realms/test/protocol/openid-connect/certs", exchange -> {
			byte[] body = jwks((RSAPublicKey) keyPair.getPublic()).getBytes(StandardCharsets.UTF_8);
			exchange.getResponseHeaders().add("Content-Type", "application/json");
			exchange.sendResponseHeaders(200, body.length);
			try (OutputStream out = exchange.getResponseBody()) {
				out.write(body);
			}
		});
		jwksServer.start();

		port = freePort();
		System.setProperty(PREFIX + "HTTP_PORT", String.valueOf(port));
		System.setProperty(PREFIX + "HTTP_HOST", "127.0.0.1");
		System.setProperty(PREFIX + "KEYCLOAK_HOST", "http://127.0.0.1:" + jwksServer.getAddress().getPort());
		System.setProperty(PREFIX + "KEYCLOAK_REALM", "test");

		server = HttpServer.builder()
				.configPrefix(PREFIX)
				.applicationName("tokenless-access-e2e-test")
				.beforeStartHandler(javalin -> javalin
						.after(ctx -> rejectionReason.set(ctx.attribute(Attribute.KEYCLOAK_TOKEN_REJECTION_REASON))))
				.build();

		server.get("protected", ctx -> {
			handlerRan.set(true);
			callerSeenByHandler.set(ctx.attribute(CALLER_ATTRIBUTE));
			ok(ctx);
		}, RoleBuilder.named(ROLE));
		server.get("open", ctx -> {
			handlerRan.set(true);
			ok(ctx);
		}, RoleBuilder.open());
		server.start();
	}

	@AfterAll
	public static void stopJwksServer() {
		jwksServer.stop(0);
	}

	@BeforeEach
	public void reset() {
		hook.set(null);
		hookCalls.set(0);
		handlerRan.set(false);
		callerSeenByHandler.set(null);
		rejectionReason.set(null);
		server.setTokenlessAccessInterceptor((ctx, roles) -> {
			hookCalls.incrementAndGet();
			return hook.get().grant(ctx, roles);
		});
	}

	@Test
	public void grantingHookLetsTheRequestThroughWithItsAttributes() throws Exception {
		hook.set((ctx, roles) -> {
			assertThat(roles).hasSize(1);
			ctx.attribute(CALLER_ATTRIBUTE, "machine-sender");
			return true;
		});

		HttpResponse<String> response = send("protected", null);

		assertThat(response.statusCode()).isEqualTo(200);
		assertThat(hookCalls.get()).isEqualTo(1);
		assertThat(handlerRan.get()).isTrue();
		assertThat(callerSeenByHandler.get()).isEqualTo("machine-sender");
	}

	@Test
	public void blankAuthorizationHeaderCountsAsTokenless() throws Exception {
		hook.set((ctx, roles) -> true);

		HttpResponse<String> response = send("protected", " ");

		assertThat(response.statusCode()).isEqualTo(200);
		assertThat(hookCalls.get()).isEqualTo(1);
	}

	@Test
	public void decliningHookAnswers401WithReason() throws Exception {
		hook.set((ctx, roles) -> false);

		HttpResponse<String> response = send("protected", null);

		assertThat(response.statusCode()).isEqualTo(401);
		assertThat(hookCalls.get()).isEqualTo(1);
		assertThat(handlerRan.get()).isFalse();
		assertThat(rejectionReason.get()).isEqualTo("No bearer token, and tokenless access was declined.");
	}

	@Test
	public void throwingHookAnswersWithItsStatus() throws Exception {
		hook.set((ctx, roles) -> {
			throw new ForbiddenException();
		});

		HttpResponse<String> response = send("protected", null);

		assertThat(response.statusCode()).isEqualTo(403);
		assertThat(hookCalls.get()).isEqualTo(1);
		assertThat(handlerRan.get()).isFalse();
	}

	@Test
	public void unreadableTokenIsRejectedWithoutTheHook() throws Exception {
		hook.set((ctx, roles) -> true);

		HttpResponse<String> response = send("protected", "Bearer not-a-jwt");

		assertThat(response.statusCode()).isEqualTo(401);
		assertThat(hookCalls.get()).isZero();
		assertThat(handlerRan.get()).isFalse();
	}

	@Test
	public void expiredTokenIsRejectedWithoutTheHook() throws Exception {
		hook.set((ctx, roles) -> true);

		HttpResponse<String> response = send("protected", "Bearer " + token(keyPair, ROLE, -60));

		assertThat(response.statusCode()).isEqualTo(401);
		assertThat(hookCalls.get()).isZero();
		assertThat(handlerRan.get()).isFalse();
	}

	@Test
	public void forgedTokenIsRejectedWithoutTheHook() throws Exception {
		hook.set((ctx, roles) -> true);
		KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
		generator.initialize(2048);
		KeyPair forger = generator.generateKeyPair();

		HttpResponse<String> response = send("protected", "Bearer " + token(forger, ROLE, 300));

		assertThat(response.statusCode()).isEqualTo(401);
		assertThat(hookCalls.get()).isZero();
		assertThat(handlerRan.get()).isFalse();
	}

	@Test
	public void tokenWithoutTheRoleIsRejectedWithoutTheHook() throws Exception {
		hook.set((ctx, roles) -> true);

		HttpResponse<String> response = send("protected", "Bearer " + token(keyPair, "reader", 300));

		assertThat(response.statusCode()).isEqualTo(403);
		assertThat(hookCalls.get()).isZero();
		assertThat(handlerRan.get()).isFalse();
	}

	@Test
	public void validTokenRunsTheHandlerWithoutTheHook() throws Exception {
		hook.set((ctx, roles) -> false);

		HttpResponse<String> response = send("protected", "Bearer " + token(keyPair, ROLE, 300));

		assertThat(response.statusCode()).isEqualTo(200);
		assertThat(hookCalls.get()).isZero();
		assertThat(handlerRan.get()).isTrue();
	}

	@Test
	public void withoutHookATokenlessRequestAnswers401() throws Exception {
		server.setTokenlessAccessInterceptor(null);

		HttpResponse<String> response = send("protected", null);

		assertThat(response.statusCode()).isEqualTo(401);
		assertThat(handlerRan.get()).isFalse();
	}

	@Test
	public void openRouteNeverConsultsTheHook() throws Exception {
		hook.set((ctx, roles) -> false);

		HttpResponse<String> response = send("open", null);

		assertThat(response.statusCode()).isEqualTo(200);
		assertThat(hookCalls.get()).isZero();
		assertThat(handlerRan.get()).isTrue();
	}

	private static void ok(final io.javalin.http.Context ctx) {
		ctx.attribute(Attribute.RESPONSE_OBJECT, null);
		ctx.attribute(Attribute.RESPONSE_STATUS, 200);
		ctx.result("ok");
	}

	private static HttpResponse<String> send(final String path, final String authorization) throws Exception {
		HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/" + path))
				.GET();
		if (authorization != null)
			builder.header("Authorization", authorization);
		return client.send(builder.build(), BodyHandlers.ofString());
	}

	private static int freePort() throws Exception {
		try (ServerSocket socket = new ServerSocket(0)) {
			return socket.getLocalPort();
		}
	}

	private static String jwks(final RSAPublicKey key) {
		return "{\"keys\":[{\"kty\":\"RSA\",\"alg\":\"RS256\",\"use\":\"sig\",\"kid\":\"test\",\"n\":\""
				+ base64Url(unsigned(key.getModulus())) + "\",\"e\":\"" + base64Url(unsigned(key.getPublicExponent()))
				+ "\"}]}";
	}

	private static String token(final KeyPair signer, final String role, final long expiresInSeconds)
			throws Exception {
		long now = System.currentTimeMillis() / 1000;
		String header = "{\"alg\":\"RS256\",\"typ\":\"JWT\",\"kid\":\"test\"}";
		String payload = "{\"exp\":" + (now + expiresInSeconds) + ",\"iat\":" + (now - 120)
				+ ",\"typ\":\"Bearer\",\"azp\":\"" + CLIENT + "\",\"preferred_username\":\"e2e-user\""
				+ ",\"resource_access\":{\"" + CLIENT + "\":{\"roles\":[\"" + role + "\"]}}}";
		String signingInput = base64Url(header.getBytes(StandardCharsets.UTF_8)) + "."
				+ base64Url(payload.getBytes(StandardCharsets.UTF_8));
		Signature signature = Signature.getInstance("SHA256withRSA");
		signature.initSign(signer.getPrivate());
		signature.update(signingInput.getBytes(StandardCharsets.US_ASCII));
		return signingInput + "." + base64Url(signature.sign());
	}

	private static byte[] unsigned(final BigInteger value) {
		byte[] bytes = value.toByteArray();
		if (bytes.length > 1 && bytes[0] == 0) {
			byte[] trimmed = new byte[bytes.length - 1];
			System.arraycopy(bytes, 1, trimmed, 0, trimmed.length);
			return trimmed;
		}
		return bytes;
	}

	private static String base64Url(final byte[] bytes) {
		return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
	}
}
