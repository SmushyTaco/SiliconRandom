# Module silicon-random-jca

Use a JCA `SecureRandom` backed by the SUN DRBG with supplemental input from SiliconRandom. The factory works without registering a provider globally.

On the module path, declare `requires com.smushytaco.siliconrandom.jca;` to access the provider and the core. To discover providers with `ServiceLoader`, also declare `uses java.security.Provider;` in the calling module.

```java
import com.smushytaco.siliconrandom.jca.SiliconSecureRandom;
import java.security.SecureRandom;

SecureRandom rng = SiliconSecureRandom.create();
byte[] bytes = new byte[32];
rng.nextBytes(bytes);
```

Use `hardwareSeeded()` to require a hardware supplement or `osSeeded()` to require native OS input.

Factory generators clear the temporary bytes used for `setSeed(long)` even if the provider rejects the seed. Arrays passed to `setSeed(byte[])` remain caller-owned.

Factory generators draw a new input for each Gaussian sample. If the JDK throws `ProviderException` during an explicit reseed or the supplement fails, resolve the failure and complete a successful `reseed()` before drawing again. Replace the generator if the failure persists. The generic wrapper from `SecureRandom.getInstance(...)` may still hold a cached Gaussian sample. Discard that wrapper after a failed reseed if you require strict recovery.
