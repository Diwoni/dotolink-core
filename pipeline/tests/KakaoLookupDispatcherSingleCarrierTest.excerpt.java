// 발췌: KakaoLookupDispatcherTest 중 carrier 1개 JVM을 새로 띄워 멈춤을 재현하는 테스트와 그 실행 본체.

	private static final Duration CHILD_PROCESS_BOUND = Duration.ofSeconds(15);
	private static final Duration CHILD_TERMINATION_BOUND = Duration.ofSeconds(5);
	private static final int CHILD_DIAGNOSTIC_LIMIT = 16 * 1024;

	@Test
	void singleCarrierSubmitDispatchAndShutdownRemainLiveInForkedJvm(
			@TempDir Path temporaryDirectory) throws Exception {
		Path output = temporaryDirectory.resolve("single-carrier-dispatcher.log");
		ProcessBuilder builder = new ProcessBuilder(
				Path.of(System.getProperty("java.home"), "bin", "java").toString(),
				"-Djdk.virtualThreadScheduler.parallelism=1",
				"-Djdk.virtualThreadScheduler.maxPoolSize=1",
				"-cp",
				System.getProperty("java.class.path"),
				SingleCarrierProbe.class.getName())
				.redirectErrorStream(true)
				.redirectOutput(output.toFile());
		builder.environment().clear();
		Process process = builder.start();

		boolean exited = false;
		try {
			exited = process.waitFor(CHILD_PROCESS_BOUND.toMillis(), TimeUnit.MILLISECONDS);
		}
		finally {
			if (!exited) {
				terminateChild(process);
			}
		}
		String diagnostic = readChildDiagnostic(output);
		assertThat(exited)
				.withFailMessage("single-carrier child did not finish:%n%s", diagnostic)
				.isTrue();
		assertThat(process.isAlive()).isFalse();
		assertThat(process.exitValue())
				.withFailMessage("single-carrier child failed:%n%s", diagnostic)
				.isZero();
	}

	private static void terminateChild(Process process) throws InterruptedException {
		process.destroy();
		if (!process.waitFor(1, TimeUnit.SECONDS)) {
			process.destroyForcibly();
			if (!process.waitFor(CHILD_TERMINATION_BOUND.toMillis(), TimeUnit.MILLISECONDS)) {
				throw new AssertionError("single-carrier child could not be terminated");
			}
		}
	}

	private static String readChildDiagnostic(Path output) throws IOException {
		try (InputStream input = Files.newInputStream(output)) {
			byte[] bytes = input.readNBytes(CHILD_DIAGNOSTIC_LIMIT + 1);
			int length = Math.min(bytes.length, CHILD_DIAGNOSTIC_LIMIT);
			String diagnostic = new String(bytes, 0, length, StandardCharsets.UTF_8);
			return bytes.length > CHILD_DIAGNOSTIC_LIMIT
					? diagnostic + System.lineSeparator() + "[truncated]"
					: diagnostic;
		}
	}

	public static final class SingleCarrierProbe {

		private SingleCarrierProbe() {
		}

		public static void main(String[] args) throws Exception {
			require(args.length == 0, "single-carrier probe does not accept arguments");
			require("1".equals(System.getProperty("jdk.virtualThreadScheduler.parallelism")),
					"virtual-thread scheduler parallelism must be one");
			require("1".equals(System.getProperty("jdk.virtualThreadScheduler.maxPoolSize")),
					"virtual-thread scheduler max pool size must be one");

			List<ProviderConcurrencyObservation> observations =
					Collections.synchronizedList(new ArrayList<>());
			AtomicInteger calls = new AtomicInteger();
			var coordinator = new BoundedProviderConcurrencyCoordinator(
					ProviderConcurrencyMode.PROVIDER_SCOPED, observations::add);
			try {
				AdmissionLease request = readyForKakao(coordinator);
				try (request; KakaoLookupDispatcher dispatcher = new KakaoLookupDispatcher(
						command -> {
							calls.incrementAndGet();
							return delivered();
						}, coordinator)) {
					awaitVirtualMarker("pinpop-kakao-single-carrier-ready");
					CompletableFuture<KakaoLookupDispatcher.LookupHandle> submitted =
							new CompletableFuture<>();
					Thread submitter = Thread.ofVirtual()
							.name("pinpop-kakao-single-carrier-submitter")
							.start(() -> {
								try {
									require(Thread.currentThread().isVirtual(),
											"submitter must be virtual");
									submitted.complete(dispatcher.submit(
											request, 1, command("single-carrier"),
											deadline(), () -> false));
								}
								catch (Throwable failure) {
									submitted.completeExceptionally(failure);
								}
							});

					KakaoLookupDispatcher.LookupHandle handle =
							submitted.get(5, TimeUnit.SECONDS);
					submitter.join(Duration.ofSeconds(5));
					require(!submitter.isAlive(), "virtual submitter did not terminate");
					require(handle.future().get(5, TimeUnit.SECONDS)
							instanceof PlaceLookupResult.Delivered,
						"fake lookup did not deliver a terminal result");
					require(handle.dispatched(), "fake lookup was not dispatched");
					require(calls.get() == 1, "fake lookup must dispatch exactly once");
					dispatcher.completeRequest(request);
				}
			}
			finally {
				coordinator.close();
			}

			awaitVirtualMarker("pinpop-kakao-single-carrier-final");
			synchronized (observations) {
				for (String metric : List.of(
						"pinpop.provider.concurrency.task.pending",
						"pinpop.provider.concurrency.task.logical.lanes",
						"pinpop.provider.concurrency.task.submitted",
						"pinpop.provider.concurrency.task.live",
						"pinpop.provider.concurrency.task.runnable",
						"pinpop.provider.concurrency.residual.dispatcher.workers")) {
					require(lastObservationValue(observations, metric) == 0,
							metric + " did not drain to zero");
				}
			}
		}

		private static long lastObservationValue(
				List<ProviderConcurrencyObservation> observations, String metric) {
			return observations.stream()
					.filter(observation -> observation.metricName().equals(metric))
					.reduce((first, second) -> second)
					.orElseThrow(() -> new AssertionError(metric + " was not observed"))
					.value();
		}

		private static void awaitVirtualMarker(String name) throws InterruptedException {
			CountDownLatch marker = new CountDownLatch(1);
			Thread.ofVirtual().name(name).start(marker::countDown);
			require(marker.await(5, TimeUnit.SECONDS), name + " did not run");
		}

		private static void require(boolean condition, String message) {
			if (!condition) {
				throw new AssertionError(message);
			}
		}
	}
