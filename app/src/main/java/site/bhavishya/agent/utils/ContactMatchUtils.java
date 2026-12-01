// Copyright 2026 PokeClaw (agents.io). All rights reserved.
// Licensed under the Apache License, Version 2.0.
// Modified by Bhavishya, 2026.

package site.bhavishya.agent.utils;

import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Set;

/**
 * Shared matching rules for contact names and phone numbers.
 *
 * The goal is not fuzzy AI matching. It is deterministic matching that is
 * tolerant to common formatting differences like:
 * - "Monica" vs "monica"
 * - "+1 604-555-1234" vs "16045551234"
 * - "6045551234" vs "5551234" in app toolbars/chat lists
 */
public final class ContactMatchUtils {
    private ContactMatchUtils() {}

    public static String normalizeText(String value) {
        if (value == null) return "";
        return value
            .trim()
            .replaceAll("[^\\p{L}\\p{Nd}]+", " ")
            .replaceAll("\\s+", " ")
            .trim()
            .toLowerCase(Locale.ROOT);
    }

    public static String digitsOnly(String value) {
        if (value == null) return "";
        return value.replaceAll("\\D+", "");
    }

    public static LinkedHashSet<String> buildNormalizedAliases(String rawTarget) {
        LinkedHashSet<String> aliases = new LinkedHashSet<>();
        for (String candidate : splitCandidates(rawTarget)) {
            addNormalizedAlias(aliases, candidate);
        }
        addNormalizedAlias(aliases, rawTarget);
        return aliases;
    }

    public static LinkedHashSet<String> buildDigitAliases(String rawTarget) {
        LinkedHashSet<String> aliases = new LinkedHashSet<>();
        for (String candidate : splitCandidates(rawTarget)) {
            addDigitAlias(aliases, candidate);
        }
        addDigitAlias(aliases, rawTarget);
        return aliases;
    }

    public static boolean matchesTarget(CharSequence text, CharSequence description, String rawTarget) {
        LinkedHashSet<String> normalizedAliases = buildNormalizedAliases(rawTarget);
        LinkedHashSet<String> digitAliases = buildDigitAliases(rawTarget);
        return matchesTarget(text, description, normalizedAliases, digitAliases);
    }

    public static boolean matchesTarget(
        CharSequence text,
        CharSequence description,
        Set<String> normalizedAliases,
        Set<String> digitAliases
    ) {
        return matchesCandidate(text != null ? text.toString() : null, normalizedAliases, digitAliases) ||
            matchesCandidate(description != null ? description.toString() : null, normalizedAliases, digitAliases);
    }

    public static boolean matchesCandidate(
        String candidate,
        Set<String> normalizedAliases,
        Set<String> digitAliases
    ) {
        if (candidate == null || candidate.isEmpty()) return false;

        String normalizedCandidate = normalizeText(candidate);
        for (String alias : normalizedAliases) {
            if (!alias.isEmpty() && normalizedCandidate.contains(alias)) {
                return true;
            }
        }

        String candidateDigits = digitsOnly(candidate);
        for (String alias : digitAliases) {
            if (!alias.isEmpty() && candidateDigits.contains(alias)) {
                return true;
            }
        }

        return false;
    }

    public static boolean matchesIdentity(String candidate, Set<String> normalizedAliases, Set<String> digitAliases) {
        if (candidate == null) return false;
        String label = candidate.replaceAll("\\p{Cf}", "").trim();
        String normalized = normalizeText(label);
        if (!normalized.isEmpty() && normalizedAliases.contains(normalized)) return true;
        // Phone aliases apply only to a whole phone label, never digits embedded in a preview.
        return label.matches("[+\\d\\s().-]+") && digitAliases.contains(digitsOnly(label));
    }

    private static void addNormalizedAlias(Set<String> aliases, String candidate) {
        String normalized = normalizeText(candidate);
        if (!normalized.isEmpty()) {
            aliases.add(normalized);
        }
    }

    private static void addDigitAlias(Set<String> aliases, String candidate) {
        String digits = digitsOnly(candidate);
        if (digits.length() < 6) return;

        aliases.add(digits);
        if (digits.length() > 10) {
            aliases.add(digits.substring(digits.length() - 10));
        }
        if (digits.length() > 8) {
            aliases.add(digits.substring(digits.length() - 8));
        }
    }

    private static String[] splitCandidates(String rawTarget) {
        if (rawTarget == null || rawTarget.isBlank()) return new String[0];
        return rawTarget.split("[|,;/]+");
    }
}
