require 'fileutils'
require 'json'
require 'ostruct'

module MoEngageScripts
  PACKAGE_CONFIG = 'package.json'
  SEMVER_PATTERN = /^(\d+)\.(\d+)\.(\d+)(?:-((?:0|[1-9]\d*|\d*[a-zA-Z-][0-9a-zA-Z-]*)(?:\.(?:0|[1-9]\d*|\d*[a-zA-Z-][0-9a-zA-Z-]*))*))?(?:\+([0-9a-zA-Z-]+(?:\.[0-9a-zA-Z-]+)*))?$/
  CHANGELOG_SPECIFIER_PATTERN = /-\s\[(major|minor|patch|NA)\]\s/
  MOENGAGE_DRY_RUN = 'MOENGAGE_DRY_RUN'
end

# Get a list of framework names that have changed since the last tag.
#
# @param [OpenStruct] The framework configuration from package.json.
# @return [Array] Array of framework names that have changes.
def get_changed_frameworks(framework_config)
  changed_frameworks = []

  # Get the most recent tag
  current_version = framework_config.version || framework_config.packages.first.version
  tag_prefix = framework_config.tagPrefix || framework_config.packages.first.tagPrefix
  latest_tag = "#{tag_prefix}#{current_version}"
  puts "Getting changes since tag: #{latest_tag}"

  # Get list of files changed since the last tag
  changed_files = `git diff --name-only #{latest_tag} HEAD`.strip.split("\n")
  if changed_files.empty?
    puts "No files changed since last tag."
    return []
  end

  # Check each framework if any of its files have changed
  (framework_config.frameworks || framework_config.packages).each do |framework|
    next if framework.testOnly
    next if changed_files.select { |file| /\b#{framework.name}\b/.match(file) }.empty?
    raise "CHANGELOG not up-to-date for #{framework.name}" if changed_files.select { |file| file.include?(framework.changelog) }.empty?
    changelog = File.read(framework.changelog)
    raise "CHANGELOG invalid for #{framework.name}" unless changelog.include?('# Release Date') && changelog.include?('## Release Version') && !changelog[MoEngageScripts::CHANGELOG_SPECIFIER_PATTERN].nil?
    changed_frameworks << framework.name
  end

  # Return unique list of changed frameworks
  return changed_frameworks.uniq
end

# Updates a version string based on the specified release type according to semantic versioning rules.
#
# This method increments the appropriate version component (major, minor, or patch) based on the 
# release type while preserving version number formatting including leading zeros. For example, 
# updating "01.02.13" with a "minor" release type would result in "01.03.00".
#
# @param [String] current The current version string in semver format (e.g., "1.2.3" or "01.02.03")
# @param [String] release_type The type of release to perform: "major", "minor", "patch", or "NA"
#   - "major": Increments major version and resets minor and patch to zero
#   - "minor": Increments minor version and resets patch to zero
#   - "patch": Increments patch version
#   - "NA": No version change
# @return [String] The updated version string
# @raise [RuntimeError] If an invalid release type is provided
def update_version(current, release_type)
  # make sure version integer length doesn't decrease
  build_version = ->(oldVer, newVer) do
    return newVer if newVer.length >= oldVer.length
    diff = oldVer.length - newVer.length
    return "#{'0' * diff}#{newVer}"
  end

  new_version = current
  current.scan(MoEngageScripts::SEMVER_PATTERN) do |major, minor, patch, prerelease|
    new_major = major
    new_minor = minor
    new_patch = patch
    case release_type
    when 'major'
      new_major = build_version.call(major, (major.to_i + 1).to_s)
      new_minor = '0' * minor.length
      new_patch = '0' * patch.length
    when 'minor'
      new_minor = build_version.call(minor, (minor.to_i + 1).to_s)
      new_patch = '0' * patch.length
    when 'patch'
      new_patch = build_version.call(patch, (patch.to_i + 1).to_s)
    when 'NA'
      next
    else
      raise "Invalid release type: #{release_type}"
    end
    new_version = "#{new_major}.#{new_minor}.#{new_patch}"
    new_version << prerelease if prerelease && !prerelease.empty?
  end
  return new_version
end

# Determines the release type by comparing two semantic version strings.
#
# This method analyzes the differences between two version strings and determines
# whether the change represents a major, minor, patch, or no change (NA).
#
# @param [String] current The current version string in semver format (e.g., "1.2.3")
# @param [String] updated The updated version string in semver format (e.g., "1.3.0")
# @return [String] The release type as one of:
#   - "major": If the major version component increased
#   - "minor": If the minor version component increased
#   - "patch": If the patch version component increased
#   - "NA": If there's no difference between the versions
# @example
#   get_release_type("1.2.3", "2.0.0") # => "major"
#   get_release_type("1.2.3", "1.3.0") # => "minor"
#   get_release_type("1.2.3", "1.2.4") # => "patch"
#   get_release_type("1.2.3", "1.2.3") # => "NA"
def get_release_type(current, updated)
  current.scan(MoEngageScripts::SEMVER_PATTERN) do |c_major, c_minor, c_patch|
    updated.scan(MoEngageScripts::SEMVER_PATTERN) do |u_major, u_minor, u_patch|
      return 'major' unless c_major.eql?(u_major)
      return 'minor' unless c_minor.eql?(u_minor)
      return 'patch' unless c_patch.eql?(u_patch)
    end
  end
  return 'NA'
end

# Convert object of OpenStruct type to Hash.
#
# @param [OpenStruct] The object to convert.
# @return [Hash] The converted Hash.
def openstruct_to_hash(object, hash = {})
  case object
  when OpenStruct then
    object.each_pair do |key, value|
      hash[key] = openstruct_to_hash(value)
    end
    hash
  when Array then
    object.map { |v| openstruct_to_hash(v) }
  else
    object
  end
end
