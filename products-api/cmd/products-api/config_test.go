package main

import (
	"log/slog"
	"strings"
	"testing"
	"time"
)

func env(values map[string]string) func(string) string {
	return func(key string) string { return values[key] }
}

func TestLoadConfig_Defaults(t *testing.T) {
	cfg, err := loadConfig(env(nil))

	if err != nil {
		t.Fatalf("unexpected error: %v", err)
	}
	want := config{
		Port:               8081,
		ShutdownTimeout:    10 * time.Second,
		ShutdownDrainDelay: 0,
		FaultInjection:     false,
		FaultSlowDelay:     5 * time.Second,
		LogLevel:           slog.LevelInfo,
	}
	if cfg != want {
		t.Errorf("got %+v, want %+v", cfg, want)
	}
}

func TestLoadConfig_Overrides(t *testing.T) {
	cfg, err := loadConfig(env(map[string]string{
		"PORT":                    "9000",
		"SHUTDOWN_TIMEOUT":        "30s",
		"SHUTDOWN_DRAIN_DELAY":    "2s",
		"FAULT_INJECTION_ENABLED": "true",
		"FAULT_SLOW_DELAY":        "3s",
		"LOG_LEVEL":               "debug",
	}))

	if err != nil {
		t.Fatalf("unexpected error: %v", err)
	}
	if cfg.Port != 9000 || cfg.ShutdownTimeout != 30*time.Second || cfg.ShutdownDrainDelay != 2*time.Second ||
		!cfg.FaultInjection || cfg.FaultSlowDelay != 3*time.Second || cfg.LogLevel != slog.LevelDebug {
		t.Errorf("overrides not applied: %+v", cfg)
	}
}

func TestLoadConfig_ReportsEveryInvalidValue(t *testing.T) {
	_, err := loadConfig(env(map[string]string{
		"PORT":                    "http",
		"SHUTDOWN_TIMEOUT":        "-1s",
		"FAULT_INJECTION_ENABLED": "maybe",
		"LOG_LEVEL":               "verbose",
	}))

	if err == nil {
		t.Fatal("expected an error for invalid configuration")
	}
	for _, name := range []string{"PORT", "SHUTDOWN_TIMEOUT", "FAULT_INJECTION_ENABLED", "LOG_LEVEL"} {
		if !strings.Contains(err.Error(), name) {
			t.Errorf("error does not mention %s: %v", name, err)
		}
	}
}
