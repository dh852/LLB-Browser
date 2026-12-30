package main

import (
	"archive/tar"
	"bufio"
	"compress/bzip2"
	"errors"
	"fmt"
	"io"
	"os"
	"path"
	"path/filepath"
)

// Достаёт из архива .tar.bz2 только названные файлы. В Windows 10 своя программа tar такие архивы не открывает.
func unpack(archive, target string, names []string) error {
	file, err := os.Open(archive)
	if err != nil {
		return err
	}
	defer file.Close()
	missing := map[string]bool{}
	for _, name := range names {
		missing[name] = true
	}
	files := tar.NewReader(bzip2.NewReader(bufio.NewReaderSize(file, 1<<20)))
	for len(missing) > 0 {
		header, err := files.Next()
		if errors.Is(err, io.EOF) {
			return fmt.Errorf("в архиве нет %v", missing)
		}
		if err != nil {
			return err
		}
		name := path.Base(header.Name)
		if header.Typeflag != tar.TypeReg || !missing[name] {
			continue
		}
		if err := save(files, filepath.Join(target, name)); err != nil {
			return err
		}
		delete(missing, name)
	}
	return nil
}

func save(from io.Reader, to string) error {
	// Оборванная распаковка не должна выглядеть законченной.
	file, err := os.Create(to + ".part")
	if err != nil {
		return err
	}
	_, err = io.Copy(file, from)
	if err := errors.Join(err, file.Close()); err != nil {
		return err
	}
	return os.Rename(to+".part", to)
}
