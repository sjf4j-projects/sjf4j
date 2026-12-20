package org.sjf4j.testbench.schema;

import java.util.List;
import java.util.regex.Pattern;
import static org.sjf4j.testbench.schema.AnsibleMetaModel.*;

/** Static validation of the full upstream schema on the typed projection. */
final class AnsibleMetaManualValidator {
    private static final Pattern COLLECTION = Pattern.compile("^[a-z_]+\\.[a-z_]+$");
    private static final Pattern NAME = Pattern.compile("^[a-z][a-z0-9_]+$");
    static boolean isValid(Meta m) {
        if (m == null) return true;
        if (m.forbidden) return false;
        if (m.collections != null) for (int i=0; i<m.collections.size(); i++) {
            String s=m.collections.get(i); if (s==null || !COLLECTION.matcher(s).find()) return false;
        }
        if (m.dependencies != null) for (int i=0; i<m.dependencies.size(); i++) if (!dependency(m.dependencies.get(i))) return false;
        return m.galaxy_info == null || galaxy(m.galaxy_info);
    }

    /** Manual reference on exactly the same projected JOJO as TypedChecks. */
    static boolean isValidTyped(AnsibleMetaTypedModel.Meta m) {
        if (m == null) return true;
        if (m.containsKey("additionalProperties")) return false;
        if (m.collections != null) for (int i = 0, n = m.collections.size(); i < n; i++) {
            String s = m.collections.get(i);
            if (s == null || !COLLECTION.matcher(s).find()) return false;
        }
        if (m.dependencies != null) for (int i = 0, n = m.dependencies.size(); i < n; i++) {
            AnsibleMetaTypedModel.Dependency d = m.dependencies.get(i);
            if (d == null || d.role == null && d.src == null && d.name == null) return false;
            if (d.scm != null && !"hg".equals(d.scm) && !"git".equals(d.scm)) return false;
            if (d.tags != null && !(d.tags instanceof String) && !strings(d.tags)) return false;
            if (d.when != null && !(d.when instanceof Boolean) && !(d.when instanceof String)
                    && !strings(d.when)) return false;
        }
        return m.galaxy_info == null || galaxyTyped(m.galaxy_info);
    }

    private static boolean galaxyTyped(AnsibleMetaTypedModel.Galaxy g) {
        var extra = g.dynamicMembers();
        boolean cloudPresent = extra.containsKey("cloud_platforms");
        if (extra.size() != (cloudPresent ? 1 : 0)) return false;
        if (!Boolean.FALSE.equals(g.standalone)
                && (g.author == null || g.description == null || g.license == null
                    || g.min_ansible_version == null)) return false;
        if (!Boolean.TRUE.equals(g.standalone)
                && (g.description == null || (cloudPresent && g.galaxy_tags != null
                    && g.min_ansible_version != null && g.namespace != null && g.platforms != null
                    && g.role_name != null && g.video_links != null))) return false;
        if (g.namespace != null && !NAME.matcher(g.namespace).find()
                || g.role_name != null && !NAME.matcher(g.role_name).find()) return false;
        if (g.galaxy_tags != null && !strings(g.galaxy_tags)) return false;
        if (g.platforms != null) for (int i = 0, n = g.platforms.size(); i < n; i++) {
            AnsibleMetaTypedModel.Platform p = g.platforms.get(i);
            if (p == null || !platform(p.name, p.versions)) return false;
        }
        return true;
    }

    private static boolean dependency(Dependency d) {
        if (d == null || d.role == null && d.src == null && d.name == null) return false;
        if (d.scm != null && !"hg".equals(d.scm) && !"git".equals(d.scm)) return false;
        if (d.tags != null && !(d.tags instanceof String) && !strings(d.tags)) return false;
        return d.when == null || d.when instanceof Boolean || d.when instanceof String || strings(d.when);
    }
    private static boolean strings(Object value) {
        if (!(value instanceof List<?> list)) return false;
        for (int i=0; i<list.size(); i++) if (!(list.get(i) instanceof String)) return false;
        return true;
    }
    private static boolean galaxy(Galaxy g) {
        // An absent standalone satisfies both properties-only if schemas.
        if (!Boolean.FALSE.equals(g.standalone) && (g.author == null || g.description == null || g.license == null || g.min_ansible_version == null)) return false;
        if (!Boolean.TRUE.equals(g.standalone) && (g.description == null || (g.cloudPresent && g.galaxy_tags != null && g.min_ansible_version != null && g.namespace != null && g.platforms != null && g.role_name != null && g.video_links != null))) return false;
        if (g.namespace != null && !NAME.matcher(g.namespace).find() || g.role_name != null && !NAME.matcher(g.role_name).find()) return false;
        if (g.galaxy_tags != null && !strings(g.galaxy_tags)) return false;
        if (g.platforms != null) for (int i=0; i<g.platforms.size(); i++) if (!platform(g.platforms.get(i))) return false;
        return true;
    }
    private static boolean platform(Platform p) {
        if (p == null) return false;
        return platform(p.name, p.versions);
    }
    private static boolean platform(String name, List<String> versions) {
        if (name != null) return versions(name, versions);
        if (versions == null) return true;
        // Missing name: a single branch must accept every version.
        for (String candidate : PLATFORM_NAMES) {
            if (versions(candidate, versions)) return true;
        }
        return false;
    }
    private static final String[] PLATFORM_NAMES = {"AIX", "Alpine", "Amazon", "Amazon Linux", "aos", "ArchLinux", "ClearLinux", "Cumulus", "NetBSD", "Debian", "DellOS", "Devuan", "DragonFlyBSD", "EL", "eos", "Fedora", "FreeBSD", "GenericBSD", "GenericLinux", "GenericUNIX", "Gentoo", "HardenedBSD", "IOS", "Junos", "Kali", "macOS", "MacOSX", "Mageia", "NXOS", "OpenBSD", "opensuse", "OpenWrt", "OracleLinux", "os10", "PAN-OS", "SLES", "SmartOS", "Solaris", "Synology", "TMOS", "Ubuntu", "vCenter", "Void Linux", "vSphere", "Windows"};
    private static boolean versions(String name, List<String> versions) {
        return switch (name) {
            case "AIX" -> versions1(versions);
            case "Alpine", "aos", "ArchLinux", "ClearLinux", "eos", "GenericBSD", "GenericLinux", "GenericUNIX", "Gentoo", "IOS", "Junos", "NXOS", "os10", "SmartOS", "Void Linux" -> versions2(versions);
            case "Amazon" -> versions3(versions);
            case "Amazon Linux" -> versions4(versions);
            case "Cumulus" -> versions5(versions);
            case "NetBSD" -> versions6(versions);
            case "Debian" -> versions7(versions);
            case "DellOS" -> versions8(versions);
            case "Devuan" -> versions9(versions);
            case "DragonFlyBSD" -> versions10(versions);
            case "EL" -> versions11(versions);
            case "Fedora" -> versions12(versions);
            case "FreeBSD" -> versions13(versions);
            case "HardenedBSD" -> versions14(versions);
            case "Kali" -> versions15(versions);
            case "macOS" -> versions16(versions);
            case "MacOSX" -> versions17(versions);
            case "Mageia" -> versions18(versions);
            case "OpenBSD" -> versions19(versions);
            case "opensuse" -> versions20(versions);
            case "OpenWrt" -> versions21(versions);
            case "OracleLinux" -> versions22(versions);
            case "PAN-OS" -> versions23(versions);
            case "SLES" -> versions24(versions);
            case "Solaris" -> versions25(versions);
            case "Synology" -> versions26(versions);
            case "TMOS" -> versions27(versions);
            case "Ubuntu" -> versions28(versions);
            case "vCenter", "vSphere" -> versions29(versions);
            case "Windows" -> versions30(versions);
            default -> false;
        };
    }

    private static boolean versions1(List<String> versions) {
        if (versions == null) return true;
        for (int i = 0, n = versions.size(); i < n; i++) {
            String version = versions.get(i);
            if (version == null) return false;
            switch (version) {
                case "6.1", "7.1", "7.2", "all" -> { }
                default -> { return false; }
            }
        }
        return true;
    }

    private static boolean versions2(List<String> versions) {
        if (versions == null) return true;
        for (int i = 0, n = versions.size(); i < n; i++) {
            String version = versions.get(i);
            if (version == null) return false;
            switch (version) {
                case "all" -> { }
                default -> { return false; }
            }
        }
        return true;
    }

    private static boolean versions3(List<String> versions) {
        if (versions == null) return true;
        for (int i = 0, n = versions.size(); i < n; i++) {
            String version = versions.get(i);
            if (version == null) return false;
            switch (version) {
                case "2013.03", "2013.09", "2014.03", "2014.09", "2015.03", "2015.09", "2016.03", "2016.09", "2017.03", "2017.09", "2017.12", "2018.03", "Candidate", "all" -> { }
                default -> { return false; }
            }
        }
        return true;
    }

    private static boolean versions4(List<String> versions) {
        if (versions == null) return true;
        for (int i = 0, n = versions.size(); i < n; i++) {
            String version = versions.get(i);
            if (version == null) return false;
            switch (version) {
                case "all", "1", "2", "2023" -> { }
                default -> { return false; }
            }
        }
        return true;
    }

    private static boolean versions5(List<String> versions) {
        if (versions == null) return true;
        for (int i = 0, n = versions.size(); i < n; i++) {
            String version = versions.get(i);
            if (version == null) return false;
            switch (version) {
                case "2.5", "3.0", "3.1", "3.2", "3.3", "3.4", "3.5", "all" -> { }
                default -> { return false; }
            }
        }
        return true;
    }

    private static boolean versions6(List<String> versions) {
        if (versions == null) return true;
        for (int i = 0, n = versions.size(); i < n; i++) {
            String version = versions.get(i);
            if (version == null) return false;
            switch (version) {
                case "8.0", "8.1", "8.2", "9.0", "9.1", "9.2", "9.3", "10.0", "all" -> { }
                default -> { return false; }
            }
        }
        return true;
    }

    private static boolean versions7(List<String> versions) {
        if (versions == null) return true;
        for (int i = 0, n = versions.size(); i < n; i++) {
            String version = versions.get(i);
            if (version == null) return false;
            switch (version) {
                case "bookworm", "bullseye", "buster", "etch", "jessie", "lenny", "sid", "squeeze", "stretch", "wheezy", "all" -> { }
                default -> { return false; }
            }
        }
        return true;
    }

    private static boolean versions8(List<String> versions) {
        if (versions == null) return true;
        for (int i = 0, n = versions.size(); i < n; i++) {
            String version = versions.get(i);
            if (version == null) return false;
            switch (version) {
                case "10", "6", "9", "all" -> { }
                default -> { return false; }
            }
        }
        return true;
    }

    private static boolean versions9(List<String> versions) {
        if (versions == null) return true;
        for (int i = 0, n = versions.size(); i < n; i++) {
            String version = versions.get(i);
            if (version == null) return false;
            switch (version) {
                case "ascii", "beowulf", "ceres", "jessie", "all" -> { }
                default -> { return false; }
            }
        }
        return true;
    }

    private static boolean versions10(List<String> versions) {
        if (versions == null) return true;
        for (int i = 0, n = versions.size(); i < n; i++) {
            String version = versions.get(i);
            if (version == null) return false;
            switch (version) {
                case "5.2", "5.4", "all" -> { }
                default -> { return false; }
            }
        }
        return true;
    }

    private static boolean versions11(List<String> versions) {
        if (versions == null) return true;
        for (int i = 0, n = versions.size(); i < n; i++) {
            String version = versions.get(i);
            if (version == null) return false;
            switch (version) {
                case "5", "6", "7", "8", "9", "all" -> { }
                default -> { return false; }
            }
        }
        return true;
    }

    private static boolean versions12(List<String> versions) {
        if (versions == null) return true;
        for (int i = 0, n = versions.size(); i < n; i++) {
            String version = versions.get(i);
            if (version == null) return false;
            switch (version) {
                case "16", "17", "18", "19", "20", "21", "22", "23", "24", "25", "26", "27", "28", "29", "30", "31", "32", "33", "34", "35", "36", "37", "38", "all" -> { }
                default -> { return false; }
            }
        }
        return true;
    }

    private static boolean versions13(List<String> versions) {
        if (versions == null) return true;
        for (int i = 0, n = versions.size(); i < n; i++) {
            String version = versions.get(i);
            if (version == null) return false;
            switch (version) {
                case "10.0", "10.1", "10.2", "10.3", "10.4", "11.0", "11.1", "11.2", "11.3", "11.4", "12.0", "12.1", "12.2", "13.0", "13.1", "13.2", "14.0", "8.0", "8.1", "8.2", "8.3", "8.4", "9.0", "9.1", "9.2", "9.3", "all" -> { }
                default -> { return false; }
            }
        }
        return true;
    }

    private static boolean versions14(List<String> versions) {
        if (versions == null) return true;
        for (int i = 0, n = versions.size(); i < n; i++) {
            String version = versions.get(i);
            if (version == null) return false;
            switch (version) {
                case "10", "11", "all" -> { }
                default -> { return false; }
            }
        }
        return true;
    }

    private static boolean versions15(List<String> versions) {
        if (versions == null) return true;
        for (int i = 0, n = versions.size(); i < n; i++) {
            String version = versions.get(i);
            if (version == null) return false;
            switch (version) {
                case "2.0", "2016", "2017", "2018", "2019", "2020", "2021", "2022", "2023", "all" -> { }
                default -> { return false; }
            }
        }
        return true;
    }

    private static boolean versions16(List<String> versions) {
        if (versions == null) return true;
        for (int i = 0, n = versions.size(); i < n; i++) {
            String version = versions.get(i);
            if (version == null) return false;
            switch (version) {
                case "Big-Sur", "Catalina", "High-Sierra", "Mojave", "Monterey", "Sierra", "all" -> { }
                default -> { return false; }
            }
        }
        return true;
    }

    private static boolean versions17(List<String> versions) {
        if (versions == null) return true;
        for (int i = 0, n = versions.size(); i < n; i++) {
            String version = versions.get(i);
            if (version == null) return false;
            switch (version) {
                case "10.10", "10.11", "10.12", "10.13", "10.14", "10.15", "10.7", "10.8", "10.9", "all" -> { }
                default -> { return false; }
            }
        }
        return true;
    }

    private static boolean versions18(List<String> versions) {
        if (versions == null) return true;
        for (int i = 0, n = versions.size(); i < n; i++) {
            String version = versions.get(i);
            if (version == null) return false;
            switch (version) {
                case "7", "8", "all" -> { }
                default -> { return false; }
            }
        }
        return true;
    }

    private static boolean versions19(List<String> versions) {
        if (versions == null) return true;
        for (int i = 0, n = versions.size(); i < n; i++) {
            String version = versions.get(i);
            if (version == null) return false;
            switch (version) {
                case "5.6", "5.7", "5.8", "5.9", "6.0", "6.1", "6.2", "6.3", "6.4", "6.5", "6.6", "6.7", "6.8", "6.9", "7.0", "7.1", "7.2", "7.3", "all" -> { }
                default -> { return false; }
            }
        }
        return true;
    }

    private static boolean versions20(List<String> versions) {
        if (versions == null) return true;
        for (int i = 0, n = versions.size(); i < n; i++) {
            String version = versions.get(i);
            if (version == null) return false;
            switch (version) {
                case "12.1", "12.2", "12.3", "13.1", "13.2", "15.0", "15.1", "15.2", "15.3", "15.4", "15.5", "42.1", "42.2", "42.3", "all" -> { }
                default -> { return false; }
            }
        }
        return true;
    }

    private static boolean versions21(List<String> versions) {
        if (versions == null) return true;
        for (int i = 0, n = versions.size(); i < n; i++) {
            String version = versions.get(i);
            if (version == null) return false;
            switch (version) {
                case "17.01", "18.06", "19.07", "21.02", "22.03", "all" -> { }
                default -> { return false; }
            }
        }
        return true;
    }

    private static boolean versions22(List<String> versions) {
        if (versions == null) return true;
        for (int i = 0, n = versions.size(); i < n; i++) {
            String version = versions.get(i);
            if (version == null) return false;
            switch (version) {
                case "7.0", "7.1", "7.2", "7.3", "7.4", "7.5", "7.6", "7.7", "7.8", "7.9", "8.0", "8.1", "8.2", "8.3", "8.4", "8.5", "8.6", "8.7", "8.8", "9.0", "9.1", "all" -> { }
                default -> { return false; }
            }
        }
        return true;
    }

    private static boolean versions23(List<String> versions) {
        if (versions == null) return true;
        for (int i = 0, n = versions.size(); i < n; i++) {
            String version = versions.get(i);
            if (version == null) return false;
            switch (version) {
                case "7.1", "8.0", "8.1", "9.0", "all" -> { }
                default -> { return false; }
            }
        }
        return true;
    }

    private static boolean versions24(List<String> versions) {
        if (versions == null) return true;
        for (int i = 0, n = versions.size(); i < n; i++) {
            String version = versions.get(i);
            if (version == null) return false;
            switch (version) {
                case "10SP3", "10SP4", "11", "11SP1", "11SP2", "11SP3", "11SP4", "12", "12SP1", "12SP2", "12SP3", "12SP4", "12SP5", "15", "15SP1", "15SP2", "15SP3", "15SP4", "15SP5", "all" -> { }
                default -> { return false; }
            }
        }
        return true;
    }

    private static boolean versions25(List<String> versions) {
        if (versions == null) return true;
        for (int i = 0, n = versions.size(); i < n; i++) {
            String version = versions.get(i);
            if (version == null) return false;
            switch (version) {
                case "10", "11.0", "11.1", "11.2", "11.3", "11.4", "all" -> { }
                default -> { return false; }
            }
        }
        return true;
    }

    private static boolean versions26(List<String> versions) {
        if (versions == null) return true;
        for (int i = 0, n = versions.size(); i < n; i++) {
            String version = versions.get(i);
            if (version == null) return false;
            switch (version) {
                case "6.0", "6.1", "6.2", "7.0", "all" -> { }
                default -> { return false; }
            }
        }
        return true;
    }

    private static boolean versions27(List<String> versions) {
        if (versions == null) return true;
        for (int i = 0, n = versions.size(); i < n; i++) {
            String version = versions.get(i);
            if (version == null) return false;
            switch (version) {
                case "12.1", "13.0", "13.1", "14.0", "all" -> { }
                default -> { return false; }
            }
        }
        return true;
    }

    private static boolean versions28(List<String> versions) {
        if (versions == null) return true;
        for (int i = 0, n = versions.size(); i < n; i++) {
            String version = versions.get(i);
            if (version == null) return false;
            switch (version) {
                case "artful", "bionic", "cosmic", "cuttlefish", "disco", "eoan", "focal", "groovy", "hirsute", "impish", "jammy", "lucid", "maverick", "natty", "oneiric", "precise", "quantal", "raring", "saucy", "trusty", "utopic", "vivid", "wily", "xenial", "yakkety", "zesty", "all" -> { }
                default -> { return false; }
            }
        }
        return true;
    }

    private static boolean versions29(List<String> versions) {
        if (versions == null) return true;
        for (int i = 0, n = versions.size(); i < n; i++) {
            String version = versions.get(i);
            if (version == null) return false;
            switch (version) {
                case "5.5", "6.0", "6.5", "6.7", "7.0", "all" -> { }
                default -> { return false; }
            }
        }
        return true;
    }

    private static boolean versions30(List<String> versions) {
        if (versions == null) return true;
        for (int i = 0, n = versions.size(); i < n; i++) {
            String version = versions.get(i);
            if (version == null) return false;
            switch (version) {
                case "2008R2", "2008x64", "2008x86", "2012", "2012R2", "2016", "2019", "2022", "all" -> { }
                default -> { return false; }
            }
        }
        return true;
    }
}
