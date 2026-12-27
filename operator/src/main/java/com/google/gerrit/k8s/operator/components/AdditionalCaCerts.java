// Copyright (C) 2026 The Android Open Source Project
//
// Licensed under the Apache License, Version 2.0 (the "License");
// you may not use this file except in compliance with the License.
// You may obtain a copy of the License at
//
// http://www.apache.org/licenses/LICENSE-2.0
//
// Unless required by applicable law or agreed to in writing, software
// distributed under the License is distributed on an "AS IS" BASIS,
// WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
// See the License for the specific language governing permissions and
// limitations under the License.

package com.google.gerrit.k8s.operator.components;

import com.google.gerrit.k8s.operator.api.model.shared.AdditionalCaCertsConfig;
import io.fabric8.kubernetes.api.model.Container;
import io.fabric8.kubernetes.api.model.ContainerBuilder;
import io.fabric8.kubernetes.api.model.EnvVar;
import io.fabric8.kubernetes.api.model.EnvVarBuilder;
import io.fabric8.kubernetes.api.model.Volume;
import io.fabric8.kubernetes.api.model.VolumeBuilder;
import io.fabric8.kubernetes.api.model.VolumeMount;
import io.fabric8.kubernetes.api.model.VolumeMountBuilder;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/**
 * Wiring for additional CA certificates.
 *
 * <p>The PEM file referenced by {@link AdditionalCaCertsConfig} is mounted read-only. A {@code
 * cert-init} init container (using the gerrit-init image) merges it with the image's public CA
 * bundle and with the JDK's {@code cacerts} truststore, writing the results to the pod's shared
 * home directory. The Gerrit, Gerrit-init and indexer containers then point Java, Python, curl and
 * git at the merged files, so the additional certificates extend rather than replace the public
 * trust anchors.
 */
public final class AdditionalCaCerts {
  public static final String VOLUME_NAME = "additional-ca-certs";
  public static final String SOURCE_MOUNT_PATH = "/var/mnt/ca/additional-ca.crt";
  public static final String CERTS_DIR = "/home/gerrit/certs";
  public static final String CA_BUNDLE_PATH = CERTS_DIR + "/ca-bundle.crt";
  public static final String TRUSTSTORE_PATH = CERTS_DIR + "/truststore.p12";
  public static final String TRUSTSTORE_PASSWORD = "changeit";
  public static final String SETUP_SCRIPT = "/var/tools/setup-additional-ca-certs";

  private static final Set<String> MANAGED_ENV_VARS =
      Set.of("SSL_CERT_FILE", "REQUESTS_CA_BUNDLE", "CURL_CA_BUNDLE", "GIT_SSL_CAINFO");

  private AdditionalCaCerts() {}

  public static boolean isEnabled(AdditionalCaCertsConfig config) {
    return config != null && config.isEnabled();
  }

  public static Volume volume(AdditionalCaCertsConfig config) {
    return new VolumeBuilder()
        .withName(VOLUME_NAME)
        .withNewSecret()
        .withSecretName(config.getSecretRef())
        .withDefaultMode(0444)
        .addNewItem()
        .withKey(config.getEffectiveKey())
        .withPath("ca.crt")
        .endItem()
        .endSecret()
        .build();
  }

  public static VolumeMount volumeMount() {
    return new VolumeMountBuilder()
        .withName(VOLUME_NAME)
        .withMountPath(SOURCE_MOUNT_PATH)
        .withSubPath("ca.crt")
        .withReadOnly(true)
        .build();
  }

  /**
   * Init container that builds the merged CA bundle and Java truststore. It must run before the
   * gerrit-init container and shares the {@code tmp} volume (mounted at {@code /home/gerrit}) with
   * the other containers of the pod.
   */
  public static Container certInitContainer(String image, String imagePullPolicy) {
    return new ContainerBuilder()
        .withName("cert-init")
        .withSecurityContext(GerritSecurityContext.forContainer())
        .withImage(image)
        .withImagePullPolicy(imagePullPolicy)
        .withCommand(SETUP_SCRIPT)
        .withArgs(SOURCE_MOUNT_PATH, CERTS_DIR)
        .addToVolumeMounts(volumeMount())
        .addToVolumeMounts(
            new VolumeMountBuilder()
                .withName("tmp")
                .withMountPath("/home/gerrit")
                .withSubPath("home")
                .build())
        .build();
  }

  public static String javaToolOptions() {
    return "-Djavax.net.ssl.trustStore="
        + TRUSTSTORE_PATH
        + " -Djavax.net.ssl.trustStorePassword="
        + TRUSTSTORE_PASSWORD
        + " -Djavax.net.ssl.trustStoreType=PKCS12";
  }

  /**
   * Returns {@code existing} with the CA-related environment variables set. Operator-managed
   * variables replace user-provided ones; a user-provided plain {@code JAVA_TOOL_OPTIONS} value is
   * kept and extended. If {@code JAVA_TOOL_OPTIONS} is provided via {@code valueFrom} it cannot be
   * merged and is left untouched.
   */
  public static List<EnvVar> envVars(List<EnvVar> existing) {
    List<EnvVar> envVars = new ArrayList<>();
    String userJavaToolOptions = null;
    boolean javaToolOptionsFromValueFrom = false;
    for (EnvVar envVar : existing) {
      if (MANAGED_ENV_VARS.contains(envVar.getName())) {
        continue;
      }
      if ("JAVA_TOOL_OPTIONS".equals(envVar.getName())) {
        if (envVar.getValue() != null) {
          userJavaToolOptions = envVar.getValue();
        } else {
          javaToolOptionsFromValueFrom = true;
          envVars.add(envVar);
        }
        continue;
      }
      envVars.add(envVar);
    }
    for (String name :
        List.of("SSL_CERT_FILE", "REQUESTS_CA_BUNDLE", "CURL_CA_BUNDLE", "GIT_SSL_CAINFO")) {
      envVars.add(new EnvVarBuilder().withName(name).withValue(CA_BUNDLE_PATH).build());
    }
    if (!javaToolOptionsFromValueFrom) {
      String value =
          userJavaToolOptions == null || userJavaToolOptions.isBlank()
              ? javaToolOptions()
              : userJavaToolOptions.trim() + " " + javaToolOptions();
      envVars.add(new EnvVarBuilder().withName("JAVA_TOOL_OPTIONS").withValue(value).build());
    }
    return envVars;
  }
}
