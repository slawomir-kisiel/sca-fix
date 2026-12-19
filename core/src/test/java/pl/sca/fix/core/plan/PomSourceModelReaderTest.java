package pl.sca.fix.core.plan;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import pl.sca.fix.core.maven.NioFileSystemAdapter;

class PomSourceModelReaderTest {
    @TempDir
    Path directory;

    @Test
    void readsDependencyExclusionsFromSourcePom() throws Exception {
        Path pom = directory.resolve("pom.xml");
        Files.writeString(pom, """
                <project xmlns="http://maven.apache.org/POM/4.0.0">
                  <modelVersion>4.0.0</modelVersion>
                  <groupId>example</groupId><artifactId>app</artifactId><version>1</version>
                  <dependencyManagement><dependencies>
                    <dependency>
                      <groupId>example</groupId><artifactId>library</artifactId><version>1.0.0</version>
                      <exclusions>
                        <exclusion><groupId>example</groupId><artifactId>excluded-a</artifactId></exclusion>
                        <exclusion><groupId>other</groupId><artifactId>excluded-b</artifactId></exclusion>
                      </exclusions>
                    </dependency>
                  </dependencies></dependencyManagement>
                </project>
                """);

        PomSourceModelReader.Model model = new PomSourceModelReader(new NioFileSystemAdapter()).read(pom);

        assertEquals(List.of("example:excluded-a", "other:excluded-b"),
                model.dependencies().get(0).exclusions());
    }
}
