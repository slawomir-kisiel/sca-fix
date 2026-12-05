package pl.sca.fix.core.dotnet.edit;

import java.nio.file.Path;
import pl.sca.fix.core.dotnet.model.DotNetChangeLocation;

public record DotNetEditRequest(Path file, DotNetChangeLocation location, String packageId,
                                String oldValue, String newValue, String expectedHash) { }
