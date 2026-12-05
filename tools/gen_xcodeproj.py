#!/usr/bin/env python3
"""Generates SilentCamera.xcodeproj (objectVersion 77, folder-synchronized groups).

The project is intentionally tiny: every target points at one or more folders on
disk (PBXFileSystemSynchronizedRootGroup), so adding a Swift file never requires
touching the project. Re-run this script only when targets or build settings change:

    python3 tools/gen_xcodeproj.py
"""
import hashlib
import os

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
PROJ = os.path.join(ROOT, "SilentCamera.xcodeproj")

BUNDLE_PREFIX = "io.github.louis1618.nosoundcamera"
DEPLOYMENT = "26.0"


def oid(*parts):
    return hashlib.md5("/".join(parts).encode()).hexdigest()[:24].upper()


COMMON_TARGET_SETTINGS = {
    "CODE_SIGN_STYLE": "Automatic",
    "CURRENT_PROJECT_VERSION": "1",
    "MARKETING_VERSION": "1.0",
    "IPHONEOS_DEPLOYMENT_TARGET": DEPLOYMENT,
    "SDKROOT": "iphoneos",
    "SUPPORTED_PLATFORMS": "\"iphoneos iphonesimulator\"",
    "SUPPORTS_MACCATALYST": "NO",
    "SUPPORTS_MAC_DESIGNED_FOR_IPHONE_IPAD": "NO",
    "SUPPORTS_XR_DESIGNED_FOR_IPHONE_IPAD": "NO",
    "TARGETED_DEVICE_FAMILY": "1",
    "SWIFT_VERSION": "5.0",
    "SWIFT_STRICT_CONCURRENCY": "minimal",
    "SWIFT_EMIT_LOC_STRINGS": "YES",
    "ENABLE_PREVIEWS": "YES",
    "GENERATE_INFOPLIST_FILE": "YES",
    "LOCALIZATION_PREFERS_STRING_CATALOGS": "NO",
}

APP_INFO = {
    "INFOPLIST_KEY_CFBundleDisplayName": "\"Silent Camera\"",
    "INFOPLIST_KEY_LSApplicationCategoryType": "\"public.app-category.photography\"",
    "INFOPLIST_KEY_NSCameraUsageDescription": "\"Silent Camera uses the camera to take photos and videos without a shutter sound.\"",
    "INFOPLIST_KEY_NSMicrophoneUsageDescription": "\"The microphone records sound for videos and Live Photos.\"",
    "INFOPLIST_KEY_NSPhotoLibraryUsageDescription": "\"Silent Camera saves your photos and videos and shows your recent captures.\"",
    "INFOPLIST_KEY_NSPhotoLibraryAddUsageDescription": "\"Silent Camera saves your photos and videos to your library.\"",
    "INFOPLIST_KEY_NSLocationWhenInUseUsageDescription": "\"Location is saved with your photos and videos when Location Tags are on.\"",
    "INFOPLIST_KEY_UIApplicationSceneManifest_Generation": "YES",
    "INFOPLIST_KEY_UIApplicationSupportsIndirectInputEvents": "YES",
    "INFOPLIST_KEY_UILaunchScreen_Generation": "YES",
    "INFOPLIST_KEY_UIStatusBarHidden": "YES",
    "INFOPLIST_KEY_UIStatusBarStyle": "UIStatusBarStyleLightContent",
    "INFOPLIST_KEY_UISupportedInterfaceOrientations": "UIInterfaceOrientationPortrait",
    "INFOPLIST_KEY_UIUserInterfaceStyle": "Dark",
    "ASSETCATALOG_COMPILER_APPICON_NAME": "AppIcon",
    "ASSETCATALOG_COMPILER_GLOBAL_ACCENT_COLOR_NAME": "AccentColor",
    "LD_RUNPATH_SEARCH_PATHS": "(\n\t\t\t\t\t\"$(inherited)\",\n\t\t\t\t\t\"@executable_path/Frameworks\",\n\t\t\t\t)",
}

EXTENSION_COMMON = {
    "SKIP_INSTALL": "YES",
    "APPLICATION_EXTENSION_API_ONLY": "YES",
    "LD_RUNPATH_SEARCH_PATHS": "(\n\t\t\t\t\t\"$(inherited)\",\n\t\t\t\t\t\"@executable_path/Frameworks\",\n\t\t\t\t\t\"@executable_path/../../Frameworks\",\n\t\t\t\t)",
    "PRODUCT_NAME": "\"$(TARGET_NAME)\"",
}

# name, product type, folders, bundle id, extra settings, folder exceptions, embeds
TARGETS = [
    {
        "name": "SilentCamera",
        "type": "com.apple.product-type.application",
        "product": "SilentCamera.app",
        "file_type": "wrapper.application",
        "folders": ["SilentCamera", "Shared", "SharedIntents"],
        "bundle": BUNDLE_PREFIX,
        "settings": dict(APP_INFO, **{"PRODUCT_NAME": "\"$(TARGET_NAME)\""}),
        "exceptions": {},
        "embeds": [
            {"name": "SilentCameraCapture", "kind": "extensionkit"},
            {"name": "SilentCameraWidgets", "kind": "foundation"},
        ],
    },
    {
        # Lock Screen camera (LockedCameraCapture). Shares all camera and UI code.
        "name": "SilentCameraCapture",
        "type": "com.apple.product-type.extensionkit-extension",
        "product": "SilentCameraCapture.appex",
        "file_type": "wrapper.extensionkit-extension",
        "folders": ["CaptureExtension", "SilentCamera", "Shared", "SharedIntents"],
        "bundle": BUNDLE_PREFIX + ".capture",
        "settings": dict(EXTENSION_COMMON, **{
            "INFOPLIST_FILE": "Config/CaptureExtension-Info.plist",
            "INFOPLIST_KEY_CFBundleDisplayName": "\"Silent Camera\"",
            "INFOPLIST_KEY_NSCameraUsageDescription": APP_INFO["INFOPLIST_KEY_NSCameraUsageDescription"],
            "INFOPLIST_KEY_NSMicrophoneUsageDescription": APP_INFO["INFOPLIST_KEY_NSMicrophoneUsageDescription"],
            "INFOPLIST_KEY_NSLocationWhenInUseUsageDescription": APP_INFO["INFOPLIST_KEY_NSLocationWhenInUseUsageDescription"],
            "SWIFT_ACTIVE_COMPILATION_CONDITIONS": "\"LOCKED_CAPTURE $(inherited)\"",
        }),
        "exceptions": {"SilentCamera": ["SilentCameraApp.swift", "Assets.xcassets"]},
        "embeds": [],
    },
    {
        # Control Center / Lock Screen / Action button control.
        "name": "SilentCameraWidgets",
        "type": "com.apple.product-type.app-extension",
        "product": "SilentCameraWidgets.appex",
        "file_type": "wrapper.app-extension",
        "folders": ["Widgets", "SharedIntents"],
        "bundle": BUNDLE_PREFIX + ".widgets",
        "settings": dict(EXTENSION_COMMON, **{
            "INFOPLIST_FILE": "Config/Widgets-Info.plist",
            "INFOPLIST_KEY_CFBundleDisplayName": "\"Silent Camera\"",
        }),
        "exceptions": {},
        "embeds": [],
    },
]

BUILD_CONFIGS = ["Debug", "Release"]

PROJECT_SETTINGS = {
    "Debug": {
        "ALWAYS_SEARCH_USER_PATHS": "NO",
        "CLANG_ENABLE_MODULES": "YES",
        "CLANG_ENABLE_OBJC_ARC": "YES",
        "COPY_PHASE_STRIP": "NO",
        "DEBUG_INFORMATION_FORMAT": "dwarf",
        "ENABLE_STRICT_OBJC_MSGSEND": "YES",
        "ENABLE_TESTABILITY": "YES",
        "ENABLE_USER_SCRIPT_SANDBOXING": "YES",
        "GCC_OPTIMIZATION_LEVEL": "0",
        "GCC_PREPROCESSOR_DEFINITIONS": "(\n\t\t\t\t\t\"DEBUG=1\",\n\t\t\t\t\t\"$(inherited)\",\n\t\t\t\t)",
        "IPHONEOS_DEPLOYMENT_TARGET": DEPLOYMENT,
        "MTL_ENABLE_DEBUG_INFO": "INCLUDE_SOURCE",
        "MTL_FAST_MATH": "YES",
        "ONLY_ACTIVE_ARCH": "YES",
        "SDKROOT": "iphoneos",
        "SWIFT_ACTIVE_COMPILATION_CONDITIONS": "\"DEBUG $(inherited)\"",
        "SWIFT_OPTIMIZATION_LEVEL": "\"-Onone\"",
    },
    "Release": {
        "ALWAYS_SEARCH_USER_PATHS": "NO",
        "CLANG_ENABLE_MODULES": "YES",
        "CLANG_ENABLE_OBJC_ARC": "YES",
        "COPY_PHASE_STRIP": "NO",
        "DEBUG_INFORMATION_FORMAT": "\"dwarf-with-dsym\"",
        "ENABLE_NS_ASSERTIONS": "NO",
        "ENABLE_STRICT_OBJC_MSGSEND": "YES",
        "ENABLE_USER_SCRIPT_SANDBOXING": "YES",
        "IPHONEOS_DEPLOYMENT_TARGET": DEPLOYMENT,
        "MTL_ENABLE_DEBUG_INFO": "NO",
        "MTL_FAST_MATH": "YES",
        "SDKROOT": "iphoneos",
        "SWIFT_COMPILATION_MODE": "wholemodule",
        "VALIDATE_PRODUCT": "YES",
    },
}


def fmt_settings(settings, indent="\t\t\t\t"):
    out = []
    for k in sorted(settings):
        out.append(f"{indent}{k} = {settings[k]};")
    return "\n".join(out)


def main():
    proj_id = oid("project")
    main_group = oid("group", "main")
    products_group = oid("group", "products")
    proj_cfg_list = oid("cfglist", "project")

    objs = {}  # section -> list of (id, text)

    def add(section, ident, text):
        objs.setdefault(section, []).append((ident, text))

    folder_ids = {}
    all_folders = []
    for t in TARGETS:
        for f in t["folders"]:
            if f not in folder_ids:
                folder_ids[f] = oid("folder", f)
                all_folders.append(f)

    # Exception sets
    exception_ids = {}
    for t in TARGETS:
        for folder, files in t["exceptions"].items():
            eid = oid("exceptions", t["name"], folder)
            exception_ids.setdefault(folder, []).append(eid)
            members = "\n".join(f"\t\t\t\t{f}," for f in files)
            add("PBXFileSystemSynchronizedBuildFileExceptionSet", eid, f"""\t\t{eid} /* Exceptions for "{folder}" folder in "{t['name']}" target */ = {{
\t\t\tisa = PBXFileSystemSynchronizedBuildFileExceptionSet;
\t\t\tmembershipExceptions = (
{members}
\t\t\t);
\t\t\ttarget = {oid('target', t['name'])} /* {t['name']} */;
\t\t}};""")

    for f in all_folders:
        exc = ""
        if f in exception_ids:
            exc_lines = "\n".join(f"\t\t\t\t{e} /* Exceptions for \"{f}\" folder */," for e in exception_ids[f])
            exc = f"\n\t\t\texceptions = (\n{exc_lines}\n\t\t\t);"
        add("PBXFileSystemSynchronizedRootGroup", folder_ids[f], f"""\t\t{folder_ids[f]} /* {f} */ = {{
\t\t\tisa = PBXFileSystemSynchronizedRootGroup;{exc}
\t\t\tpath = {f};
\t\t\tsourceTree = "<group>";
\t\t}};""")

    product_refs = []
    for t in TARGETS:
        pid = oid("product", t["name"])
        product_refs.append((pid, t["product"]))
        add("PBXFileReference", pid, f"""\t\t{pid} /* {t['product']} */ = {{isa = PBXFileReference; explicitFileType = "{t['file_type']}"; includeInIndex = 0; path = "{t['product']}"; sourceTree = BUILT_PRODUCTS_DIR; }};""")

    # Groups
    children = "\n".join(f"\t\t\t\t{folder_ids[f]} /* {f} */," for f in all_folders)
    add("PBXGroup", main_group, f"""\t\t{main_group} = {{
\t\t\tisa = PBXGroup;
\t\t\tchildren = (
{children}
\t\t\t\t{products_group} /* Products */,
\t\t\t);
\t\t\tsourceTree = "<group>";
\t\t}};""")
    prod_children = "\n".join(f"\t\t\t\t{p} /* {n} */," for p, n in product_refs)
    add("PBXGroup", products_group, f"""\t\t{products_group} /* Products */ = {{
\t\t\tisa = PBXGroup;
\t\t\tchildren = (
{prod_children}
\t\t\t);
\t\t\tname = Products;
\t\t\tsourceTree = "<group>";
\t\t}};""")

    target_ids = []
    for t in TARGETS:
        tid = oid("target", t["name"])
        target_ids.append((tid, t["name"]))
        src = oid("phase", t["name"], "sources")
        fw = oid("phase", t["name"], "frameworks")
        res = oid("phase", t["name"], "resources")
        for pid, kind, name in [(src, "PBXSourcesBuildPhase", "Sources"), (fw, "PBXFrameworksBuildPhase", "Frameworks"), (res, "PBXResourcesBuildPhase", "Resources")]:
            add(kind, pid, f"""\t\t{pid} /* {name} */ = {{
\t\t\tisa = {kind};
\t\t\tbuildActionMask = 2147483647;
\t\t\tfiles = (
\t\t\t);
\t\t\trunOnlyForDeploymentPostprocessing = 0;
\t\t}};""")
        phases = [src, fw, res]
        deps = []
        kinds = {
            "foundation": ("Embed Foundation Extensions", "13", '""'),
            "extensionkit": ("Embed ExtensionKit Extensions", "16", '"$(EXTENSIONS_FOLDER_PATH)"'),
        }
        for kind, (phase_name, spec, dst) in kinds.items():
            embeds = [e["name"] for e in t["embeds"] if e["kind"] == kind]
            if not embeds:
                continue
            embed_phase = oid("phase", t["name"], "embed", kind)
            files = []
            for e in embeds:
                bf = oid("buildfile", t["name"], e)
                files.append(f"\t\t\t\t{bf} /* {e}.appex in {phase_name} */,")
                add("PBXBuildFile", bf, f"""\t\t{bf} /* {e}.appex in {phase_name} */ = {{isa = PBXBuildFile; fileRef = {oid('product', e)} /* {e}.appex */; settings = {{ATTRIBUTES = (RemoveHeadersOnCopy, ); }}; }};""")
                dep = oid("dep", t["name"], e)
                proxy = oid("proxy", t["name"], e)
                deps.append(dep)
                add("PBXTargetDependency", dep, f"""\t\t{dep} /* PBXTargetDependency */ = {{
\t\t\tisa = PBXTargetDependency;
\t\t\ttarget = {oid('target', e)} /* {e} */;
\t\t\ttargetProxy = {proxy} /* PBXContainerItemProxy */;
\t\t}};""")
                add("PBXContainerItemProxy", proxy, f"""\t\t{proxy} /* PBXContainerItemProxy */ = {{
\t\t\tisa = PBXContainerItemProxy;
\t\t\tcontainerPortal = {proj_id} /* Project object */;
\t\t\tproxyType = 1;
\t\t\tremoteGlobalIDString = {oid('target', e)};
\t\t\tremoteInfo = {e};
\t\t}};""")
            joined = "\n".join(files)
            add("PBXCopyFilesBuildPhase", embed_phase, f"""\t\t{embed_phase} /* {phase_name} */ = {{
\t\t\tisa = PBXCopyFilesBuildPhase;
\t\t\tbuildActionMask = 2147483647;
\t\t\tdstPath = {dst};
\t\t\tdstSubfolderSpec = {spec};
\t\t\tfiles = (
{joined}
\t\t\t);
\t\t\tname = "{phase_name}";
\t\t\trunOnlyForDeploymentPostprocessing = 0;
\t\t}};""")
            phases.append(embed_phase)

        cfg_list = oid("cfglist", t["name"])
        cfg_ids = []
        for c in BUILD_CONFIGS:
            cid = oid("cfg", t["name"], c)
            cfg_ids.append((cid, c))
            s = dict(COMMON_TARGET_SETTINGS)
            s.update(t["settings"])
            s["PRODUCT_BUNDLE_IDENTIFIER"] = t["bundle"]
            add("XCBuildConfiguration", cid, f"""\t\t{cid} /* {c} */ = {{
\t\t\tisa = XCBuildConfiguration;
\t\t\tbuildSettings = {{
{fmt_settings(s)}
\t\t\t}};
\t\t\tname = {c};
\t\t}};""")
        cfgs = "\n".join(f"\t\t\t\t{cid} /* {c} */," for cid, c in cfg_ids)
        add("XCConfigurationList", cfg_list, f"""\t\t{cfg_list} /* Build configuration list for PBXNativeTarget "{t['name']}" */ = {{
\t\t\tisa = XCConfigurationList;
\t\t\tbuildConfigurations = (
{cfgs}
\t\t\t);
\t\t\tdefaultConfigurationIsVisible = 0;
\t\t\tdefaultConfigurationName = Release;
\t\t}};""")

        phase_lines = "\n".join(f"\t\t\t\t{p}," for p in phases)
        dep_lines = "\n".join(f"\t\t\t\t{d} /* PBXTargetDependency */," for d in deps)
        folder_lines = "\n".join(f"\t\t\t\t{folder_ids[f]} /* {f} */," for f in t["folders"])
        add("PBXNativeTarget", tid, f"""\t\t{tid} /* {t['name']} */ = {{
\t\t\tisa = PBXNativeTarget;
\t\t\tbuildConfigurationList = {cfg_list} /* Build configuration list for PBXNativeTarget "{t['name']}" */;
\t\t\tbuildPhases = (
{phase_lines}
\t\t\t);
\t\t\tbuildRules = (
\t\t\t);
\t\t\tdependencies = (
{dep_lines}
\t\t\t);
\t\t\tfileSystemSynchronizedGroups = (
{folder_lines}
\t\t\t);
\t\t\tname = {t['name']};
\t\t\tpackageProductDependencies = (
\t\t\t);
\t\t\tproductName = {t['name']};
\t\t\tproductReference = {oid('product', t['name'])} /* {t['product']} */;
\t\t\tproductType = "{t['type']}";
\t\t}};""")

    # Project
    pcfg_ids = []
    for c in BUILD_CONFIGS:
        cid = oid("cfg", "project", c)
        pcfg_ids.append((cid, c))
        add("XCBuildConfiguration", cid, f"""\t\t{cid} /* {c} */ = {{
\t\t\tisa = XCBuildConfiguration;
\t\t\tbuildSettings = {{
{fmt_settings(PROJECT_SETTINGS[c])}
\t\t\t}};
\t\t\tname = {c};
\t\t}};""")
    cfgs = "\n".join(f"\t\t\t\t{cid} /* {c} */," for cid, c in pcfg_ids)
    add("XCConfigurationList", proj_cfg_list, f"""\t\t{proj_cfg_list} /* Build configuration list for PBXProject "SilentCamera" */ = {{
\t\t\tisa = XCConfigurationList;
\t\t\tbuildConfigurations = (
{cfgs}
\t\t\t);
\t\t\tdefaultConfigurationIsVisible = 0;
\t\t\tdefaultConfigurationName = Release;
\t\t}};""")

    target_attrs = "\n".join(f"\t\t\t\t\t{tid} = {{\n\t\t\t\t\t\tCreatedOnToolsVersion = 26.0;\n\t\t\t\t\t}};" for tid, _ in target_ids)
    target_list = "\n".join(f"\t\t\t\t{tid} /* {n} */," for tid, n in target_ids)
    add("PBXProject", proj_id, f"""\t\t{proj_id} /* Project object */ = {{
\t\t\tisa = PBXProject;
\t\t\tattributes = {{
\t\t\t\tBuildIndependentTargetsInParallel = 1;
\t\t\t\tLastSwiftUpdateCheck = 2600;
\t\t\t\tLastUpgradeCheck = 2600;
\t\t\t\tTargetAttributes = {{
{target_attrs}
\t\t\t\t}};
\t\t\t}};
\t\t\tbuildConfigurationList = {proj_cfg_list} /* Build configuration list for PBXProject "SilentCamera" */;
\t\t\tdevelopmentRegion = en;
\t\t\thasScannedForEncodings = 0;
\t\t\tknownRegions = (
\t\t\t\ten,
\t\t\t\tko,
\t\t\t\tBase,
\t\t\t);
\t\t\tmainGroup = {main_group};
\t\t\tminimizedProjectReferenceProxies = 1;
\t\t\tpreferredProjectObjectVersion = 77;
\t\t\tproductRefGroup = {products_group} /* Products */;
\t\t\tprojectDirPath = "";
\t\t\tprojectRoot = "";
\t\t\ttargets = (
{target_list}
\t\t\t);
\t\t}};""")

    order = [
        "PBXBuildFile", "PBXContainerItemProxy", "PBXCopyFilesBuildPhase", "PBXFileReference",
        "PBXFileSystemSynchronizedBuildFileExceptionSet", "PBXFileSystemSynchronizedRootGroup",
        "PBXFrameworksBuildPhase", "PBXGroup", "PBXNativeTarget", "PBXProject",
        "PBXResourcesBuildPhase", "PBXSourcesBuildPhase", "PBXTargetDependency",
        "XCBuildConfiguration", "XCConfigurationList",
    ]
    body = []
    for sec in order:
        if sec not in objs:
            continue
        body.append(f"\n/* Begin {sec} section */")
        for _, text in sorted(objs[sec]):
            body.append(text)
        body.append(f"/* End {sec} section */")

    content = "// !$*UTF8*$!\n{\n\tarchiveVersion = 1;\n\tclasses = {\n\t};\n\tobjectVersion = 77;\n\tobjects = {\n" + "\n".join(body) + f"\n\t}};\n\trootObject = {proj_id} /* Project object */;\n}}\n"

    os.makedirs(PROJ, exist_ok=True)
    with open(os.path.join(PROJ, "project.pbxproj"), "w") as fh:
        fh.write(content)

    # Workspace + shared scheme
    ws = os.path.join(PROJ, "project.xcworkspace")
    os.makedirs(ws, exist_ok=True)
    with open(os.path.join(ws, "contents.xcworkspacedata"), "w") as fh:
        fh.write('<?xml version="1.0" encoding="UTF-8"?>\n<Workspace\n   version = "1.0">\n   <FileRef\n      location = "self:">\n   </FileRef>\n</Workspace>\n')

    schemes = os.path.join(PROJ, "xcshareddata", "xcschemes")
    os.makedirs(schemes, exist_ok=True)
    app = TARGETS[0]
    tid = oid("target", app["name"])
    ref = f"""<BuildableReference
               BuildableIdentifier = "primary"
               BlueprintIdentifier = "{tid}"
               BuildableName = "{app['product']}"
               BlueprintName = "{app['name']}"
               ReferencedContainer = "container:SilentCamera.xcodeproj">
            </BuildableReference>"""
    scheme = f"""<?xml version="1.0" encoding="UTF-8"?>
<Scheme
   LastUpgradeVersion = "2600"
   version = "1.7">
   <BuildAction
      parallelizeBuildables = "YES"
      buildImplicitDependencies = "YES">
      <BuildActionEntries>
         <BuildActionEntry
            buildForTesting = "YES"
            buildForRunning = "YES"
            buildForProfiling = "YES"
            buildForArchiving = "YES"
            buildForAnalyzing = "YES">
            {ref}
         </BuildActionEntry>
      </BuildActionEntries>
   </BuildAction>
   <TestAction
      buildConfiguration = "Debug"
      selectedDebuggerIdentifier = "Xcode.DebuggerFoundation.Debugger.LLDB"
      selectedLauncherIdentifier = "Xcode.DebuggerFoundation.Launcher.LLDB"
      shouldUseLaunchSchemeArgsEnv = "YES">
   </TestAction>
   <LaunchAction
      buildConfiguration = "Debug"
      selectedDebuggerIdentifier = "Xcode.DebuggerFoundation.Debugger.LLDB"
      selectedLauncherIdentifier = "Xcode.DebuggerFoundation.Launcher.LLDB"
      launchStyle = "0"
      useCustomWorkingDirectory = "NO"
      ignoresPersistentStateOnLaunch = "NO"
      debugDocumentVersioning = "YES"
      debugServiceExtension = "internal"
      allowLocationSimulation = "YES">
      <BuildableProductRunnable
         runnableDebuggingMode = "0">
         {ref}
      </BuildableProductRunnable>
   </LaunchAction>
   <ProfileAction
      buildConfiguration = "Release"
      shouldUseLaunchSchemeArgsEnv = "YES"
      savedToolIdentifier = ""
      useCustomWorkingDirectory = "NO"
      debugDocumentVersioning = "YES">
      <BuildableProductRunnable
         runnableDebuggingMode = "0">
         {ref}
      </BuildableProductRunnable>
   </ProfileAction>
   <AnalyzeAction
      buildConfiguration = "Debug">
   </AnalyzeAction>
   <ArchiveAction
      buildConfiguration = "Release"
      revealArchiveInOrganizer = "YES">
   </ArchiveAction>
</Scheme>
"""
    with open(os.path.join(schemes, "SilentCamera.xcscheme"), "w") as fh:
        fh.write(scheme)
    print("wrote", PROJ)


if __name__ == "__main__":
    main()
