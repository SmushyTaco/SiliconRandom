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
import com.smushytaco.siliconrandom.config.RandomConfig;
import com.smushytaco.siliconrandom.exception.SiliconRandomException;
import com.smushytaco.siliconrandom.jca.SiliconRandomProvider;
import com.smushytaco.siliconrandom.listener.RandomListener;
import com.smushytaco.siliconrandom.platform.SourceInfo;
import com.smushytaco.siliconrandom.report.GenerationReport;

import java.security.SecureRandom;
import java.util.Set;

/** Exercises native access and JCA from a named consumer module. */
final class Main {
    static void main() throws Exception {
        var core = SiliconRandom.class.getModule();
        if (!core.isNamed()) throw new AssertionError("Missing module");
        String root = core.getName();
        var expected = Set.of(root, root + ".config", root + ".exception", root + ".listener",
                root + ".platform", root + ".report");
        for (String name : core.getPackages()) {
            if (core.isExported(name) != expected.contains(name) || core.isOpen(name))
                throw new AssertionError("Unexpected module visibility for " + name);
        }
        SourceInfo info = Source.OS.info();
        if (!info.available()) throw new AssertionError(info);
        try {
            var rng = RandomConfig.operatingSystem().toBuilder().listener(new RandomListener() {}).build();
            GenerationReport report = rng.generate(new byte[8]);
            if (report.bytesFrom(Source.OS) != 8) throw new AssertionError(report);
        } catch (SiliconRandomException failure) {
            throw new AssertionError(failure.source().name(), failure);
        }
        if (!SiliconRandom.capabilities().nativeLibraryLoaded())
            throw new AssertionError(SiliconRandom.capabilities().sources());
        SecureRandom.getInstance("SiliconDRBG", new SiliconRandomProvider()).nextLong();
    }
}
