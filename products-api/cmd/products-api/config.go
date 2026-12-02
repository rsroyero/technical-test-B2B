package main

import (
	"fmt"
	"log/slog"
	"strconv"
	"strings"
	"time"
)

type config struct {
	Port               int
	ShutdownTimeout    time.Duration
	ShutdownDrainDelay time.Duration
	FaultInjection     bool
	FaultSlowDelay     time.Duration
	LogLevel           slog.Level
}

func defaultConfig() config {
	return config{
		Port:               8081,
		ShutdownTimeout:    10 * time.Second,
		ShutdownDrainDelay: 0,
		FaultInjection:     false,
		FaultSlowDelay:     5 * time.Second,
		LogLevel:           slog.LevelInfo,
	}
}

func loadConfig(getenv func(string) string) (config, error) {
	cfg := defaultConfig()
	env := envReader{getenv: getenv}

	env.port("PORT", &cfg.Port)
	env.duration("SHUTDOWN_TIMEOUT", &cfg.ShutdownTimeout)
	env.duration("SHUTDOWN_DRAIN_DELAY", &cfg.ShutdownDrainDelay)
	env.boolean("FAULT_INJECTION_ENABLED", &cfg.FaultInjection)
	env.duration("FAULT_SLOW_DELAY", &cfg.FaultSlowDelay)
	env.logLevel("LOG_LEVEL", &cfg.LogLevel)

	if len(env.problems) > 0 {
		return config{}, fmt.Errorf("invalid configuration: %s", strings.Join(env.problems, "; "))
	}
	return cfg, nil
}

type envReader struct {
	getenv   func(string) string
	problems []string
}

func (e *envReader) port(name string, target *int) {
	if value := e.getenv(name); value != "" {
		port, err := strconv.Atoi(value)
		if err != nil || port < 1 || port > 65535 {
			e.invalid(name, "a number between 1 and 65535", value)
			return
		}
		*target = port
	}
}

func (e *envReader) duration(name string, target *time.Duration) {
	if value := e.getenv(name); value != "" {
		duration, err := time.ParseDuration(value)
		if err != nil || duration < 0 {
			e.invalid(name, "a non-negative duration such as 10s", value)
			return
		}
		*target = duration
	}
}

func (e *envReader) boolean(name string, target *bool) {
	if value := e.getenv(name); value != "" {
		enabled, err := strconv.ParseBool(value)
		if err != nil {
			e.invalid(name, "true or false", value)
			return
		}
		*target = enabled
	}
}

func (e *envReader) logLevel(name string, target *slog.Level) {
	if value := e.getenv(name); value != "" {
		var level slog.Level
		if err := level.UnmarshalText([]byte(value)); err != nil {
			e.invalid(name, "debug, info, warn or error", value)
			return
		}
		*target = level
	}
}

func (e *envReader) invalid(name, expected, got string) {
	e.problems = append(e.problems, fmt.Sprintf("%s must be %s, got %q", name, expected, got))
}
