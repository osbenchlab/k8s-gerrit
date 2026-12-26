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

import static com.google.common.truth.Truth.assertThat;

import com.google.gerrit.k8s.operator.Constants.ClusterMode;
import com.google.gerrit.k8s.operator.OperatorContext;
import com.google.gerrit.k8s.operator.api.model.cluster.GerritCluster;
import com.google.gerrit.k8s.operator.api.model.cluster.GerritClusterSpec;
import com.google.gerrit.k8s.operator.api.model.gerrit.Gerrit;
import com.google.gerrit.k8s.operator.api.model.gerrit.GerritSpec;
import com.google.gerrit.k8s.operator.api.model.gerrit.GerritTemplate;
import com.google.gerrit.k8s.operator.api.model.gerrit.GerritTemplateSpec;
import com.google.gerrit.k8s.operator.api.model.shared.AdditionalCaCertsConfig;
import com.google.gerrit.k8s.operator.gerrit.config.GerritConfigBuilder;
import io.fabric8.kubernetes.api.model.Container;
import io.fabric8.kubernetes.api.model.EnvVar;
import io.fabric8.kubernetes.api.model.EnvVarBuilder;
import io.fabric8.kubernetes.api.model.ObjectMetaBuilder;
import io.fabric8.kubernetes.api.model.Volume;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

public class AdditionalCaCertsTest {

  @BeforeAll
  public static void setup() {
    OperatorContext.createInstance(ClusterMode.HIGH_AVAILABILITY, "cluster.local");
  }

  private static AdditionalCaCertsConfig config(String secretRef) {
    AdditionalCaCertsConfig config = new AdditionalCaCertsConfig();
    config.setSecretRef(secretRef);
    return config;
  }

  @Test
  public void envVarsPointToMergedBundleAndTruststore() {
    List<EnvVar> envVars =
        AdditionalCaCerts.envVars(
            List.of(
                new EnvVarBuilder().withName("SSL_CERT_FILE").withValue("/old").build(),
                new EnvVarBuilder().withName("JAVA_TOOL_OPTIONS").withValue("-Xmx1g").build(),
                new EnvVarBuilder().withName("OTHER").withValue("value").build()));
    Map<String, String> byName =
        envVars.stream().collect(Collectors.toMap(EnvVar::getName, EnvVar::getValue));

    assertThat(byName.get("SSL_CERT_FILE")).isEqualTo(AdditionalCaCerts.CA_BUNDLE_PATH);
    assertThat(byName.get("REQUESTS_CA_BUNDLE")).isEqualTo(AdditionalCaCerts.CA_BUNDLE_PATH);
    assertThat(byName.get("CURL_CA_BUNDLE")).isEqualTo(AdditionalCaCerts.CA_BUNDLE_PATH);
    assertThat(byName.get("GIT_SSL_CAINFO")).isEqualTo(AdditionalCaCerts.CA_BUNDLE_PATH);
    assertThat(byName.get("JAVA_TOOL_OPTIONS")).contains("-Xmx1g");
    assertThat(byName.get("JAVA_TOOL_OPTIONS"))
        .contains("-Djavax.net.ssl.trustStore=" + AdditionalCaCerts.TRUSTSTORE_PATH);
    assertThat(byName.get("OTHER")).isEqualTo("value");
    assertThat(envVars.stream().filter(e -> e.getName().equals("SSL_CERT_FILE")).count())
        .isEqualTo(1);
  }

  @Test
  public void volumeMountsSecretKeyAsCaCrt() {
    AdditionalCaCertsConfig config = config("corp-ca");
    config.setKey("tls.crt");
    Volume volume = AdditionalCaCerts.volume(config);

    assertThat(volume.getName()).isEqualTo(AdditionalCaCerts.VOLUME_NAME);
    assertThat(volume.getSecret().getSecretName()).isEqualTo("corp-ca");
    assertThat(volume.getSecret().getItems()).hasSize(1);
    assertThat(volume.getSecret().getItems().get(0).getKey()).isEqualTo("tls.crt");
    assertThat(volume.getSecret().getItems().get(0).getPath()).isEqualTo("ca.crt");
    assertThat(AdditionalCaCerts.volumeMount().getMountPath())
        .isEqualTo(AdditionalCaCerts.SOURCE_MOUNT_PATH);
    assertThat(AdditionalCaCerts.volumeMount().getReadOnly()).isTrue();
  }

  @Test
  public void certInitContainerRunsSetupScript() {
    Container container = AdditionalCaCerts.certInitContainer("gerrit-init:latest", "Always");

    assertThat(container.getName()).isEqualTo("cert-init");
    assertThat(container.getCommand()).containsExactly(AdditionalCaCerts.SETUP_SCRIPT);
    assertThat(container.getArgs())
        .containsExactly(AdditionalCaCerts.SOURCE_MOUNT_PATH, AdditionalCaCerts.CERTS_DIR)
        .inOrder();
    assertThat(container.getSecurityContext().getReadOnlyRootFilesystem()).isTrue();
    assertThat(container.getSecurityContext().getRunAsNonRoot()).isTrue();
  }

  @Test
  public void clusterLevelConfigIsInheritedAndTemplateOverrides() {
    GerritCluster cluster = new GerritCluster();
    cluster.setMetadata(new ObjectMetaBuilder().withName("gerrit").withNamespace("gerrit").build());
    GerritClusterSpec clusterSpec = new GerritClusterSpec();
    clusterSpec.setAdditionalCaCerts(config("cluster-ca"));
    cluster.setSpec(clusterSpec);

    GerritTemplate template = new GerritTemplate();
    template.setMetadata(new ObjectMetaBuilder().withName("gerrit").build());
    template.setSpec(new GerritTemplateSpec());

    assertThat(template.toGerrit(cluster).getSpec().getAdditionalCaCerts().getSecretRef())
        .isEqualTo("cluster-ca");

    template.getSpec().setAdditionalCaCerts(config("template-ca"));
    assertThat(template.toGerrit(cluster).getSpec().getAdditionalCaCerts().getSecretRef())
        .isEqualTo("template-ca");
  }

  @Test
  public void gerritConfigUsesMergedTruststoreWhenEnabled() {
    Gerrit gerrit = new Gerrit();
    GerritSpec spec = new GerritSpec();
    spec.setAdditionalCaCerts(config("corp-ca"));
    gerrit.setSpec(spec);

    String config = new GerritConfigBuilder(gerrit).build().toText();

    assertThat(config).contains("-Djavax.net.ssl.trustStore=" + AdditionalCaCerts.TRUSTSTORE_PATH);
    assertThat(config).contains("-Djavax.net.ssl.trustStoreType=PKCS12");
    assertThat(config).doesNotContain("/var/gerrit/etc/keystore");
  }

  @Test
  public void gerritConfigKeepsLegacyKeystoreWhenDisabled() {
    Gerrit gerrit = new Gerrit();
    gerrit.setSpec(new GerritSpec());

    String config = new GerritConfigBuilder(gerrit).build().toText();

    assertThat(config).contains("-Djavax.net.ssl.trustStore=/var/gerrit/etc/keystore");
  }
}
