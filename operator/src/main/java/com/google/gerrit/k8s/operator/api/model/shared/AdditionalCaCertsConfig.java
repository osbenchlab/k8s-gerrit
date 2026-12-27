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

package com.google.gerrit.k8s.operator.api.model.shared;

import com.fasterxml.jackson.annotation.JsonIgnore;
import java.util.Objects;

/**
 * Additional CA certificates (PEM) that are trusted in addition to the public CA certificates
 * shipped with the container images. The certificates are made available to Java, Python and curl
 * in the Gerrit and Gerrit-init containers.
 */
public class AdditionalCaCertsConfig {
  public static final String DEFAULT_KEY = "ca.crt";

  private String secretRef;
  private String key = DEFAULT_KEY;

  public String getSecretRef() {
    return secretRef;
  }

  public void setSecretRef(String secretRef) {
    this.secretRef = secretRef;
  }

  public String getKey() {
    return key;
  }

  public void setKey(String key) {
    this.key = key;
  }

  @JsonIgnore
  public boolean isEnabled() {
    return secretRef != null && !secretRef.isBlank();
  }

  @JsonIgnore
  public String getEffectiveKey() {
    return key == null || key.isBlank() ? DEFAULT_KEY : key;
  }

  @Override
  public int hashCode() {
    return Objects.hash(key, secretRef);
  }

  @Override
  public boolean equals(Object obj) {
    if (this == obj) return true;
    if (obj == null) return false;
    if (getClass() != obj.getClass()) return false;
    AdditionalCaCertsConfig other = (AdditionalCaCertsConfig) obj;
    return Objects.equals(key, other.key) && Objects.equals(secretRef, other.secretRef);
  }

  @Override
  public String toString() {
    return "AdditionalCaCertsConfig [secretRef=" + secretRef + ", key=" + key + "]";
  }
}
