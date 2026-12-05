package pl.sca.fix.core.platform;

import pl.sca.fix.core.pipeline.BuildPlatform;

/** Common registration point for platform-specific discovery and execution adapters. */
public interface PlatformAdapter {
    BuildPlatform platform();
}
