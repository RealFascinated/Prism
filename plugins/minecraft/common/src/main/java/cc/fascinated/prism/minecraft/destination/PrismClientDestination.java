package cc.fascinated.prism.minecraft.destination;

import cc.fascinated.prism.client.Actor;
import cc.fascinated.prism.client.ClientIp;
import cc.fascinated.prism.client.Histogram;
import cc.fascinated.prism.client.Point;
import cc.fascinated.prism.client.PrismClient;
import cc.fascinated.prism.client.PrismError;
import cc.fascinated.prism.client.ServerRegistration;
import cc.fascinated.prism.client.ServerRegistrationResult;
import cc.fascinated.prism.client.collector.CollectorScheduler;
import cc.fascinated.prism.client.delivery.ConnectionHealth;
import cc.fascinated.prism.client.delivery.DeliveryStats;
import cc.fascinated.prism.client.lifecycle.ActivitySource;
import cc.fascinated.prism.client.lifecycle.ActorLifecycle;
import cc.fascinated.prism.client.lifecycle.LifecycleOptions;
import cc.fascinated.prism.minecraft.config.ConfigRoot;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;

/** The production {@link PrismDestination}, backed by the shared Java client. */
public final class PrismClientDestination implements PrismDestination {

	private final PrismClient client;

	private PrismClientDestination(PrismClient client) {
		this.client = client;
	}

	/**
	 * Opens a client for one configuration. The server ID is added to every event property and metric label as
	 * {@code server}, which pins all data of this installation to its ID.
	 *
	 * @param config the validated settings
	 * @param errorListener receives problems the client could not resolve by itself
	 * @return the destination
	 */
	public static PrismClientDestination open(ConfigRoot config, Consumer<PrismError> errorListener) {
		String serverId = config.server().id;
		PrismClient client = PrismClient.builder()
			.baseUrl(config.prism().url)
			.apiKey(config.prism().apiKey)
			.defaultProperties(Map.of("server", serverId))
			.defaultLabels(Map.of("server", serverId))
			.errorListener(errorListener)
			.build();
		return new PrismClientDestination(client);
	}

	/**
	 * Returns the collector scheduler of this connection. Its collectors stop when the connection closes, so a
	 * replacement connection needs its collectors registered again.
	 *
	 * @return the scheduler
	 */
	public CollectorScheduler collectors() {
		return client.collectors();
	}

	/**
	 * Returns a histogram of this connection, named and labelled as given. Its observations are sent as buckets in each
	 * window, with the default labels of the client added.
	 *
	 * @param name the metric name
	 * @param labels the label set; may be empty
	 * @return the histogram
	 */
	public Histogram histogram(String name, Map<String, String> labels) {
		return client.histogram(name, labels);
	}

	@Override
	public CompletableFuture<ServerRegistrationResult> registerServer(ServerRegistration registration) {
		return client.registerServer(registration);
	}

	@Override
	public boolean queuePoint(Point point) {
		return client.queuePoint(point);
	}

	@Override
	public boolean queuePointWithClientIp(Point point, ClientIp clientIp) {
		return client.queueWithClientIp(point, clientIp);
	}

	@Override
	public ConnectionHealth health() {
		return client.health();
	}

	@Override
	public DeliveryStats deliveryStats() {
		return client.deliveryStats();
	}

	@Override
	public CompletableFuture<Void> closeAsync() {
		return client.closeAsync();
	}

	@Override
	public ActorLifecycle lifecycle(LifecycleOptions options, ActivitySource activitySource) {
		return client.lifecycle(options, activitySource);
	}

	@Override
	public boolean traits(Actor actor, Map<String, Object> traits) {
		return client.traits(actor, traits);
	}
}
