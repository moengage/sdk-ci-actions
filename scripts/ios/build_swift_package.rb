#!/usr/bin/ruby

# Usage:
# Build Swift Package

require 'json'
require 'ostruct'
require_relative 'common'

def get_devices
  # get device to test
  devices = JSON.parse(`xcrun simctl list --json devices available`.strip!)['devices'].flat_map do |runtime, devices|
    devices.map do |device|
      device['runtime'] = runtime
      device
    end
  end

  ios_device = devices.find do |device|
    device['runtime'].include?('iOS')
  end
  tvos_device = devices.find do |device|
    device['runtime'].include?('tvOS')
  end

  return ios_device, tvos_device
end

package = JSON.parse(`swift package dump-package`, {object_class: OpenStruct})
ios_device, tvos_device = get_devices
system("xcodebuild clean build -scheme #{package.name} -sdk iphonesimulator -destination 'id=#{ios_device['udid']}'", out: STDOUT, exception: true)
if package.platforms.any? { |p| p.platformName == 'tvos' }
  system("xcodebuild clean build -scheme #{package.name} -sdk appletvsimulator -destination 'id=#{tvos_device['udid']}'", out: STDOUT, exception: true)
end
