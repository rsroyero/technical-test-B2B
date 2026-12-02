package main

import (
	"fmt"
	"log/slog"
	"strconv"
	"time"
)

// config is read from environment variables; every value has a default suitable for local runs.
type config struct {
	Port               int
	ShutdownTimeout    time.Duration // max time to finish in-flight requests on shutdown
	ShutdownDrainDelay time.Duration // time /health reports DOWN before the server stops accepting
	FaultInjection     bool
	FaultSlowDelay     time.Duration
	LogLevel           slog.Level
}

func loadConfig(getenv func(string) string) (config, error) {
	cfg := config{
		Port:               8081,
		ShutdownTimeout:    10 * time.Second,
		ShutdownDrainDelay: 0,
		FaultInjection:     false,
		FaultSlowDelay:     5 * time.Second,
		LogLevel:           slog.LevelInfo,
	}

	var errs []error
	if v := getenv("PORT"); v != "" {
		port, err := strconv.Atoi(v)
		if err != nil || port < 1 || port > 65535 {
			errs = append(errs, fmt.Errorf("PORT must be a number between 1 and 65535, got %q", v))
		}
		cfg.Port = port
	}
	readDuration(getenv, "SHUTDOWN_TIMEOUT", &cfg.ShutdownTimeout, &errs)
	readDuration(getenv, "SHUTDOWN_DRAIN_DELAY", &cfg.ShutdownDrainDelay, &errs)
	readDuration(getenv, "FAULT_SLOW_DELAY", &cfg.FaultSlowDelay, &errs)
	if v := getenv("FAULT_INJECTION_ENABLED"); v != "" {
		enabled, err := strconv.ParseBool(v)
		if err != nil {
			errs = append(errs, fmt.Errorf("FAULT_INJECTION_ENABLED must be true or false, got %q", v))
		}
		cfg.FaultInjection = enabled
	}
	if v := getenv("LOG_LEVEL"); v != "" {
		if err := cfg.LogLevel.UnmarshalText([]byte(v)); err != nil {
			errs = append(errs, fmt.Errorf("LOG_LEVEL must be debug, info, warn or error, got %q", v))
		}
	}

	if len(errs) > 0 {
		return config{}, fmt.Errorf("invalid configuration: %v", errs)
	}
	return cfg, nil
}

func readDuration(getenv func(string) string, name string, target *time.Duration, errs *[]error) {
	v := getenv(name)
	if v == "" {
		return
	}
	d, err := time.ParseDuration(v)
	if err != nil || d < 0 {
		*errs = append(*errs, fmt.Errorf("%s must be a non-negative duration such as 10s, got %q", name, v))
		return
	}
	*target = d
}
