package com.ject.oogachaka.global.config;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import org.flywaydb.core.api.MigrationInfo;
import org.flywaydb.core.api.MigrationVersion;
import org.flywaydb.core.extensibility.CoreMigrationType;

final class MissionMigrationFixtures {
    private MissionMigrationFixtures() { }
    static MissionSchemaProbeCommand.Applied applied(MissionMigrationContract.Spec spec, int rank) {
        return new MissionSchemaProbeCommand.Applied(rank, spec.script(), spec.description(), "SQL", spec.checksum(), true);
    }
    static MigrationInfo resolved(MissionMigrationContract.Spec spec) {
        var value = mock(MigrationInfo.class);
        when(value.getVersion()).thenReturn(MigrationVersion.fromVersion(spec.version()));
        when(value.getScript()).thenReturn(spec.script());
        when(value.getDescription()).thenReturn(spec.description());
        when(value.getType()).thenReturn(CoreMigrationType.SQL);
        when(value.getChecksum()).thenReturn(spec.checksum());
        return value;
    }
}
