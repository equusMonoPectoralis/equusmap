// Package engine runs the search, routing and transit programs, which are the
// official ones, unchanged. Each waits for the data that "prepare" writes, and
// starts again when other data takes its place.
package engine

import (
	"context"
	"fmt"
	"log/slog"
	"os/exec"
	"syscall"
	"time"
)

type Engine struct {
	Name string
	// URL answers 200 when the engine works.
	URL string
	// Data names the data to serve. Empty: there is none yet.
	Data func() string
	// Built names the data that the engine can serve now.
	Built func() string
	// Build makes the data ready, while the engine still serves the previous one. May be nil.
	Build func(ctx context.Context, data string) error
	// Swap puts the data in place, while the engine is stopped. May be nil.
	Swap func() error
	// Running is called again and again while the engine runs. May be nil.
	Running func(data string)
	// Clear is called when there is no data any more. Nil: the data is only being replaced.
	Clear   func()
	Command func() *exec.Cmd
}

// Times between two looks at the data, and before a failed build is tried again.
var poll, retry = 3 * time.Second, 10 * time.Minute

// Run returns an error when the engine stops by itself: Docker then starts the container again.
func (e Engine) Run(ctx context.Context, log *slog.Logger) error {
	var p *process
	defer func() { p.stop() }()
	current, told := "", false
	for ; ctx.Err() == nil; sleep(ctx, poll) {
		if p != nil {
			select {
			case err := <-p.ended:
				p = nil
				return fmt.Errorf("%s stopped: %v", e.Name, err)
			default:
			}
		}
		data := e.Data()
		if data == "" {
			if p != nil && e.Clear == nil {
				continue
			}
			if !told {
				log.Info("waiting for data", "engine", e.Name)
				told = true
			}
			p.stop()
			p, current = nil, ""
			if e.Clear != nil {
				e.Clear()
			}
			continue
		}
		if p != nil && data == current {
			if e.Running != nil {
				e.Running(data)
			}
			continue
		}
		if e.Build != nil && e.Built() != data {
			log.Info("building", "engine", e.Name)
			if err := e.Build(ctx, data); err != nil {
				if ctx.Err() == nil {
					log.Error("build failed", "engine", e.Name, "error", err, "retry_in", retry)
					sleep(ctx, retry)
				}
				continue
			}
		}
		p.stop()
		p = nil
		if e.Swap != nil && e.Built() != data {
			if err := e.Swap(); err != nil {
				return err
			}
		}
		var err error
		if p, err = start(e.Command()); err != nil {
			return err
		}
		current, told = data, false
		log.Info("started", "engine", e.Name)
	}
	return nil
}

type process struct {
	cmd   *exec.Cmd
	ended chan error
}

func start(cmd *exec.Cmd) (*process, error) {
	// Its own group: an engine that is a script stops with everything it started.
	cmd.SysProcAttr = &syscall.SysProcAttr{Setpgid: true}
	if err := cmd.Start(); err != nil {
		return nil, err
	}
	p := &process{cmd, make(chan error, 1)}
	go func() { p.ended <- cmd.Wait() }()
	return p, nil
}

func (p *process) stop() {
	if p == nil {
		return
	}
	syscall.Kill(-p.cmd.Process.Pid, syscall.SIGTERM)
	select {
	case <-p.ended:
	case <-time.After(8 * time.Second):
		syscall.Kill(-p.cmd.Process.Pid, syscall.SIGKILL)
		<-p.ended
	}
}

func sleep(ctx context.Context, d time.Duration) {
	select {
	case <-ctx.Done():
	case <-time.After(d):
	}
}
