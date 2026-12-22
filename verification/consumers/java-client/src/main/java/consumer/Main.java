/*
 * Copyright 2026 Nikan Radan
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 * https://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package consumer;

import com.smushytaco.siliconrandom.SiliconRandom;
import com.smushytaco.siliconrandom.Source;
import com.smushytaco.siliconrandom.exception.NoAvailableSourceException;
import com.smushytaco.siliconrandom.platform.Backend;
import com.smushytaco.siliconrandom.platform.FailureReason;
import com.smushytaco.siliconrandom.platform.FailureStage;
import com.smushytaco.siliconrandom.platform.SourceInfo;

/** Exercises the published Java library on the class path without native access. */
final class Main {
    static void main() {
        var generator = SiliconRandom.prefer(Source.OS, Source.JDK);
        var rejected = generator.selectionReport().attempts().getFirst();
        if (rejected.failureReason().orElseThrow() != FailureReason.NATIVE_ACCESS_DISABLED
                || rejected.failure().orElseThrow().stage() != FailureStage.DISCOVERY
                || rejected.retryable() || rejected.integrityFailure()) throw new AssertionError(rejected);
        var snapshot = new SourceInfo(rejected.source(), rejected.failure());
        if (snapshot.backend() != Backend.FFM || snapshot.nativeWordSize() != 0
                || Source.JDK.backend() != Backend.JCA || Source.RDRAND.nativeWordSize() != 64)
            throw new AssertionError(snapshot);
        try {
            SiliconRandom.prefer(Source.OS, Source.RDSEED);
            throw new AssertionError("Expected both native candidates to fail");
        } catch (NoAvailableSourceException error) {
            if (error.hasRetryableFailure() || error.hasIntegrityFailure()) throw error;
        }
        var report = generator.generate(new byte[32]);
        if (report.bytesFrom(Source.JDK) != 32) throw new AssertionError(report);
    }
}
