#!/usr/bin/env bash
# Shared repository guardrail check for Linkpoint-Android:
#   1. Verifies file existence, on-disk execute permissions, and Git index mode 100755
#      for all required executable scripts/hooks (including .githooks/pre-push).
#   2. Runs the GitHub Actions SHA-pinning check (tools/ci/check_pinned_actions.sh).
#   3. Validates .github/dependabot.yml schema, no Gradle wildcard "*" catch-all group,
#      minor/patch-only grouping, isolation of high-risk toolchain updates, and parity
#      between `# dependabot-hold:` markers in gradle/libs.versions.toml and Gradle ignore rules.
#   4. Validates .github/rulesets/main-protection.json schema, enforcement, no admin
#      bypass, strict up-to-date checks, and exact match against CI job names.

set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
REPO_ROOT="$(cd "$SCRIPT_DIR/../.." && pwd)"
cd "$REPO_ROOT"

REQUIRED_EXECUTABLES=(
    "gradlew"
    ".githooks/pre-commit"
    ".githooks/pre-push"
    "tools/compile_materials.sh"
    "tools/ci/setup_filament_matc.sh"
    "tools/ci/check_pinned_actions.sh"
    "tools/ci/check_repo_guardrails.sh"
    "tools/ci/apply_main_ruleset.sh"
    "tools/ci/summarize_verification_diff.py"
)

in_git_repo=false
if git rev-parse --is-inside-work-tree >/dev/null 2>&1; then
    in_git_repo=true
fi

violations=0

check_exec_file() {
    local path="$1"

    if [ ! -f "$path" ]; then
        echo "check_repo_guardrails error: required file '$path' is missing." >&2
        violations=$((violations + 1))
        return
    fi

    if [ ! -x "$path" ]; then
        echo "check_repo_guardrails error: '$path' is not executable on disk." >&2
        echo "Fix with: chmod +x $path && git update-index --chmod=+x $path" >&2
        violations=$((violations + 1))
    fi

    if [ "$in_git_repo" = true ]; then
        local stage_lines
        stage_lines="$(git ls-files --stage -- "$path" || true)"
        if [ -z "$stage_lines" ]; then
            echo "check_repo_guardrails error: '$path' is not tracked in the git index (expected mode 100755)." >&2
            echo "Fix with: chmod +x $path && git add --chmod=+x $path" >&2
            violations=$((violations + 1))
        else
            while IFS= read -r stage_line; do
                [ -z "$stage_line" ] && continue
                local mode="${stage_line%% *}"
                if [ "$mode" != "100755" ]; then
                    echo "check_repo_guardrails error: '$path' has git index mode $mode (expected 100755)." >&2
                    echo "Fix with: chmod +x $path && git update-index --chmod=+x $path" >&2
                    violations=$((violations + 1))
                fi
            done <<< "$stage_lines"
        fi
    fi
}

for req_file in "${REQUIRED_EXECUTABLES[@]}"; do
    check_exec_file "$req_file"
done

if [ "$violations" -gt 0 ]; then
    exit 1
fi

echo "[check_repo_guardrails] OK: all ${#REQUIRED_EXECUTABLES[@]} required files exist, are executable on disk, and have git index mode 100755."

./tools/ci/check_pinned_actions.sh

ruby -ryaml -rjson -e '
repo_root = ARGV[0]
errors = []

# 1. Validate .github/dependabot.yml
dependabot_path = File.join(repo_root, ".github", "dependabot.yml")
dependabot = YAML.safe_load(File.read(dependabot_path), permitted_classes: [], aliases: false)

errors << "dependabot.yml: version must be 2" unless dependabot.is_a?(Hash) && dependabot["version"] == 2
updates = dependabot["updates"]
errors << "dependabot.yml: updates must be a non-empty array" unless updates.is_a?(Array) && !updates.empty?

if updates.is_a?(Array)
  gh_actions = updates.find { |u| u["package-ecosystem"] == "github-actions" }
  if gh_actions.nil?
    errors << "dependabot.yml: missing github-actions ecosystem"
  else
    gh_groups = gh_actions["groups"] || {}
    gh_group = gh_groups["github-actions"]
    if gh_group.nil?
      errors << "dependabot.yml: missing github-actions group"
    else
      ut = (gh_group["update-types"] || []).sort
      unless ut == %w[minor patch]
        errors << "dependabot.yml: github-actions group update-types must be [minor, patch], got #{ut.inspect}"
      end
    end
  end

  gradle = updates.find { |u| u["package-ecosystem"] == "gradle" }
  if gradle.nil?
    errors << "dependabot.yml: missing gradle ecosystem"
  else
    groups = gradle["groups"] || {}
    if groups.empty?
      errors << "dependabot.yml: gradle must define risk-tiered groups"
    end

    lockstep_groups = %w[kotlin-plugins filament-runtime]

    groups.each do |name, cfg|
      patterns = cfg["patterns"] || []
      if patterns.include?("*")
        errors << "dependabot.yml: gradle group #{name.inspect} must not use wildcard pattern \"*\""
      end
      next if lockstep_groups.include?(name)

      ut = (cfg["update-types"] || []).sort
      unless ut == %w[minor patch]
        errors << "dependabot.yml: gradle group #{name.inspect} update-types must be [minor, patch], got #{ut.inspect}"
      end
    end

    matching_groups = lambda do |dep|
      groups.select do |_name, cfg|
        pats = cfg["patterns"] || []
        excl = cfg["exclude-patterns"] || []
        pats.any? { |p| File.fnmatch?(p, dep) } && excl.none? { |e| File.fnmatch?(e, dep) }
      end.keys
    end

    # Standalone high-risk toolchain & networking dependencies MUST NOT match any group.
    isolated_deps = [
      "com.android.application",
      "com.android.tools.build:gradle",
      "com.google.devtools.ksp",
      "gradle",
      "org.gradle:gradle-wrapper",
      "com.squareup.okhttp3:okhttp",
      "com.diffplug.spotless"
    ]
    isolated_deps.each do |dep|
      matched = matching_groups.call(dep)
      unless matched.empty?
        errors << "dependabot.yml: high-risk dependency #{dep.inspect} must not match any group, matched #{matched.inspect}"
      end
    end

    # Tightly coupled multi-artifact ecosystems MUST match ONLY their dedicated lockstep group.
    expected_lockstep = {
      "org.jetbrains.kotlin.android" => "kotlin-plugins",
      "org.jetbrains.kotlin.jvm" => "kotlin-plugins",
      "org.jetbrains.kotlin.plugin.compose" => "kotlin-plugins",
      "org.jetbrains.kotlin.plugin.serialization" => "kotlin-plugins",
      "com.google.android.filament:filament-android" => "filament-runtime",
      "com.google.android.filament:filamat-android" => "filament-runtime"
    }
    expected_lockstep.each do |dep, expected_group|
      matched = matching_groups.call(dep)
      unless matched == [expected_group]
        errors << "dependabot.yml: lockstep dependency #{dep.inspect} expected group #{expected_group.inspect}, matched #{matched.inspect}"
      end
    end

    # Routine libraries MUST match their expected minor/patch group.
    expected_grouped = {
      "androidx.compose:compose-bom" => "androidx",
      "androidx.activity:activity-compose" => "androidx",
      "androidx.lifecycle:lifecycle-runtime-compose" => "androidx",
      "androidx.media3:media3-exoplayer" => "androidx",
      "org.jetbrains.kotlinx:kotlinx-coroutines-core" => "kotlinx",
      "org.jetbrains.kotlinx:kotlinx-serialization-json" => "kotlinx",
      "io.coil-kt.coil3:coil-compose" => "app-libraries",
      "io.getstream:stream-webrtc-android" => "app-libraries",
      "junit:junit" => "app-libraries",
      "org.json:json" => "app-libraries"
    }
    expected_grouped.each do |dep, expected_group|
      matched = matching_groups.call(dep)
      unless matched == [expected_group]
        errors << "dependabot.yml: routine dependency #{dep.inspect} expected group #{expected_group.inspect}, matched #{matched.inspect}"
      end
    end

    # Parse structured `# dependabot-hold:` markers from gradle/libs.versions.toml
    # and enforce bidirectional parity with gradle ignore rules in .github/dependabot.yml.
    catalog_path = File.join(repo_root, "gradle", "libs.versions.toml")
    if !File.exist?(catalog_path)
      errors << "gradle/libs.versions.toml: file not found"
    else
      section = nil
      holds = []
      ref_modules = Hash.new { |h, k| h[k] = [] }

      File.readlines(catalog_path, chomp: true).each_with_index do |raw_line, idx|
        line_no = idx + 1
        stripped = raw_line.strip
        next if stripped.empty?

        if stripped =~ /^\[([a-zA-Z0-9_.-]+)\]\s*(?:#.*)?$/
          section = Regexp.last_match(1)
          next
        end
        next if stripped.start_with?("#")

        case section
        when "versions"
          if raw_line =~ /^\s*([A-Za-z0-9_.-]+)\s*=\s*"([^"]+)"(?:\s*#\s*(.*))?$/
            key = Regexp.last_match(1)
            ver = Regexp.last_match(2)
            comment = (Regexp.last_match(3) || "").strip
            if comment.include?("dependabot-hold:")
              hold_body = comment.sub(/^.*?dependabot-hold:\s*/, "")
              fields = {}
              hold_body.scan(/([a-zA-Z0-9_-]+)="([^"]*)"/) do |k, v|
                fields[k] = v
              end
              missing_fields = %w[dependency max sdk reason].select { |f| fields[f].nil? || fields[f].empty? }
              if !missing_fields.empty?
                errors << "gradle/libs.versions.toml:#{line_no}: dependabot-hold on #{key.inspect} is missing required field(s): #{missing_fields.join(", ")}"
              else
                if fields["max"] != ver
                  errors << "gradle/libs.versions.toml:#{line_no}: dependabot-hold on #{key.inspect} has max=#{fields["max"].inspect} but pinned version is #{ver.inspect}"
                end
                holds << {
                  key: key,
                  line: line_no,
                  dependency: fields["dependency"],
                  max: fields["max"],
                  sdk: fields["sdk"],
                  reason: fields["reason"]
                }
              end
            end
          elsif raw_line.include?("dependabot-hold:")
            errors << "gradle/libs.versions.toml:#{line_no}: malformed dependabot-hold entry"
          end
        when "libraries"
          if raw_line =~ /module\s*=\s*"([^"]+)"/ && raw_line =~ /version\.ref\s*=\s*"([^"]+)"/
            mod = raw_line[/module\s*=\s*"([^"]+)"/, 1]
            ref = raw_line[/version\.ref\s*=\s*"([^"]+)"/, 1]
            ref_modules[ref] << mod
          end
        when "plugins"
          if raw_line =~ /id\s*=\s*"([^"]+)"/ && raw_line =~ /version\.ref\s*=\s*"([^"]+)"/
            pid = raw_line[/id\s*=\s*"([^"]+)"/, 1]
            ref = raw_line[/version\.ref\s*=\s*"([^"]+)"/, 1]
            ref_modules[ref] << pid
          end
        end
      end

      holds.each do |hold|
        linked = ref_modules[hold[:key]]
        if linked.empty? || linked.none? { |m| File.fnmatch?(hold[:dependency], m) }
          errors << "gradle/libs.versions.toml:#{hold[:line]}: dependabot-hold dependency #{hold[:dependency].inspect} does not match any library/plugin referencing version key #{hold[:key].inspect} (found #{linked.inspect})"
        end
      end

      ignores = gradle["ignore"]
      if !ignores.nil? && !ignores.is_a?(Array)
        errors << "dependabot.yml: gradle ignore must be an array"
        ignores = []
      end
      ignores ||= []

      holds.each do |hold|
        expected_constraint = ">#{hold[:max]}"
        matching_ignore = ignores.find do |ig|
          ig.is_a?(Hash) &&
            ig["dependency-name"] == hold[:dependency] &&
            ig["versions"].is_a?(Array) &&
            ig["versions"].include?(expected_constraint)
        end
        if matching_ignore.nil?
          errors << "dependabot.yml: missing gradle ignore rule for held dependency #{hold[:dependency].inspect} with version constraint #{expected_constraint.inspect} (held in gradle/libs.versions.toml:#{hold[:line]} key #{hold[:key].inspect} for #{hold[:sdk]}: #{hold[:reason]})"
        end
      end

      ignores.each_with_index do |ig, idx|
        unless ig.is_a?(Hash) && ig["dependency-name"].is_a?(String) && ig["versions"].is_a?(Array) && !ig["versions"].empty?
          errors << "dependabot.yml: gradle ignore[#{idx}] must define dependency-name and non-empty versions array"
          next
        end
        dep_name = ig["dependency-name"]
        matching_hold = holds.find do |hold|
          hold[:dependency] == dep_name && ig["versions"].include?(">#{hold[:max]}")
        end
        if matching_hold.nil?
          errors << "dependabot.yml: gradle ignore rule for #{dep_name.inspect} (#{ig["versions"].inspect}) has no matching `# dependabot-hold:` annotation in gradle/libs.versions.toml"
        end
      end
    end
  end
end

# 2. Validate .github/rulesets/main-protection.json against workflows
ruleset_path = File.join(repo_root, ".github", "rulesets", "main-protection.json")
ruleset = JSON.parse(File.read(ruleset_path))

errors << "main-protection.json: target must be branch" unless ruleset["target"] == "branch"
errors << "main-protection.json: enforcement must be active" unless ruleset["enforcement"] == "active"
errors << "main-protection.json: bypass_actors must be empty" unless ruleset["bypass_actors"] == []

includes = ruleset.dig("conditions", "ref_name", "include") || []
errors << "main-protection.json: ref_name.include must contain refs/heads/main" unless includes.include?("refs/heads/main")

rules = ruleset["rules"] || []
rule_types = rules.map { |r| r["type"] }
%w[deletion non_fast_forward pull_request required_status_checks].each do |req_type|
  errors << "main-protection.json: missing required rule #{req_type.inspect}" unless rule_types.include?(req_type)
end

rsc = rules.find { |r| r["type"] == "required_status_checks" }
if rsc
  params = rsc["parameters"] || {}
  unless params["strict_required_status_checks_policy"] == true
    errors << "main-protection.json: strict_required_status_checks_policy must be true"
  end

  workflow_job_names = []
  %w[ci.yml opensim-live.yml].each do |wf_name|
    wf = YAML.safe_load(File.read(File.join(repo_root, ".github", "workflows", wf_name)), permitted_classes: [Symbol], aliases: true)
    (wf["jobs"] || {}).each do |job_id, job|
      next unless job.is_a?(Hash)

      if job["uses"].is_a?(String) && job["uses"].start_with?("./.github/workflows/")
        caller_label = job["name"] || job_id
        callee_path = File.join(repo_root, job["uses"].delete_prefix("./"))
        if File.exist?(callee_path)
          callee = YAML.safe_load(File.read(callee_path), permitted_classes: [Symbol], aliases: true)
          (callee["jobs"] || {}).each_value do |callee_job|
            workflow_job_names << "#{caller_label} / #{callee_job["name"]}" if callee_job.is_a?(Hash) && callee_job["name"]
          end
        else
          errors << "#{wf_name}: reusable workflow #{job["uses"].inspect} does not exist"
        end
      elsif job["name"]
        workflow_job_names << job["name"]
      end
    end
  end

  expected_contexts = [
    "verify / Core & MockGrid JVM Tests",
    "verify / Android App Unit Tests & Lint",
    "verify / Android App Debug & Release APKs",
    "OpenSim Live Gate"
  ]
  actual_contexts = (params["required_status_checks"] || []).map { |c| c["context"] }
  unless actual_contexts.sort == expected_contexts.sort
    errors << "main-protection.json: required_status_checks must be #{expected_contexts.inspect}, got #{actual_contexts.inspect}"
  end
  actual_contexts.each do |ctx|
    unless workflow_job_names.include?(ctx)
      errors << "main-protection.json: required status check #{ctx.inspect} does not match any job name in ci.yml/reusable-verify.yml/opensim-live.yml"
    end
  end
end

unless errors.empty?
  errors.each { |e| STDERR.puts "check_repo_guardrails error: #{e}" }
  exit 1
end

puts "[check_repo_guardrails] OK: Dependabot risk-tiered groups, main branch ruleset definition, and pre-push hook verified."
' "$REPO_ROOT"
