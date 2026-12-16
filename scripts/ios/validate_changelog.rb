#!/usr/bin/ruby

require 'fileutils'
require 'json'
require_relative 'common'

framework_config = JSON.parse(File.read(MoEngageScripts::PACKAGE_CONFIG), {object_class: OpenStruct})
changed_frameworks = get_changed_frameworks(framework_config)
puts "The following frameworks have changes: #{changed_frameworks.join(', ')}"
