// 발췌: 캐시 HIT로 Gemini 호출을 건너뛸 때, 건너뛴 사실을 coordinator에 기록하고 다음 단계로 간다.

				if (cached instanceof SourceContextCacheResult.Found found) {
					if (found.origin() != SourceContextCacheResult.Origin.HIT) {
						return sourceCacheFailure(mode,source,command.requestId(),SourceContextCacheResult.Reason.INTEGRITY_FAILURE,false);
					}
					if (deadlineReached(active, overallDeadline)) {
						return sourceDeadline(mode,source,command.requestId());
					}
					try {
						this.concurrency.recordStageBypass(new StageBypassCommand(
								admission,
								ProviderStage.GEMINI,
								StageBypassReason.VALIDATED_SOURCE_CONTEXT_CACHE));
					}
					catch (CancellationException exception) {
						return sourceDeadline(mode,source,command.requestId());
					}
					winner = found.record();
					origin = ContextOrigin.SHARED_VALIDATED_CACHE;
				}
