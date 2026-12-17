// SPDX-License-Identifier: GPL-3.0-or-later

// xbackup writes a directory as a gzip tar on stdout, with its user.* extended
// attributes (where ikernel keeps iOS owners, modes and flags). It only reads.
// Android's tar cannot save them.
package main

import (
	"archive/tar"
	"compress/gzip"
	"fmt"
	"io"
	"io/fs"
	"os"
	"path/filepath"
	"strings"
	"syscall"
)

func xattrs(p string) (map[string]string, error) {
	n, err := syscall.Listxattr(p, nil)
	if err != nil || n == 0 {
		return nil, err
	}
	list := make([]byte, n)
	if n, err = syscall.Listxattr(p, list); err != nil {
		return nil, err
	}
	out := map[string]string{}
	for _, name := range strings.Split(string(list[:n]), "\x00") {
		if !strings.HasPrefix(name, "user.") {
			continue
		}
		size, err := syscall.Getxattr(p, name, nil)
		if err != nil {
			return nil, err
		}
		value := make([]byte, size)
		if size > 0 {
			if size, err = syscall.Getxattr(p, name, value); err != nil {
				return nil, err
			}
		}
		out["SCHILY.xattr."+name] = string(value[:size])
	}
	return out, nil
}

func export(dir string, w io.Writer) (files, attrs int, err error) {
	gz, err := gzip.NewWriterLevel(w, gzip.BestSpeed)
	if err != nil {
		return
	}
	tw := tar.NewWriter(gz)
	links := map[[2]uint64]string{}
	err = filepath.WalkDir(dir, func(p string, d fs.DirEntry, err error) error {
		if err != nil {
			return err
		}
		info, err := os.Lstat(p)
		if err != nil {
			return err
		}
		if info.Mode()&(os.ModeSocket|os.ModeDevice) != 0 {
			return nil
		}
		target := ""
		if info.Mode()&os.ModeSymlink != 0 {
			if target, err = os.Readlink(p); err != nil {
				return err
			}
		}
		h, err := tar.FileInfoHeader(info, target)
		if err != nil {
			return err
		}
		rel, err := filepath.Rel(dir, p)
		if err != nil {
			return err
		}
		h.Name = "root"
		if rel != "." {
			h.Name += "/" + filepath.ToSlash(rel)
		}
		if info.IsDir() {
			h.Name += "/"
		}
		h.Format = tar.FormatPAX
		h.Uname, h.Gname = "", ""
		if st, ok := info.Sys().(*syscall.Stat_t); ok && info.Mode().IsRegular() && st.Nlink > 1 {
			key := [2]uint64{uint64(st.Dev), uint64(st.Ino)}
			if first, seen := links[key]; seen {
				h.Typeflag, h.Linkname, h.Size = tar.TypeLink, first, 0
			} else {
				links[key] = h.Name
			}
		}
		// user.* attributes exist only on regular files and directories.
		if h.Typeflag == tar.TypeReg || h.Typeflag == tar.TypeDir {
			if h.PAXRecords, err = xattrs(p); err != nil {
				return fmt.Errorf("attributes of %s: %w", p, err)
			}
			attrs += len(h.PAXRecords)
		}
		if err := tw.WriteHeader(h); err != nil {
			return fmt.Errorf("%s: %w", p, err)
		}
		files++
		if h.Typeflag != tar.TypeReg {
			return nil
		}
		f, err := os.Open(p)
		if err != nil {
			return err
		}
		defer f.Close()
		if _, err := io.CopyN(tw, f, h.Size); err != nil {
			return fmt.Errorf("%s: %w", p, err)
		}
		return nil
	})
	if err != nil {
		return
	}
	if err = tw.Close(); err != nil {
		return
	}
	err = gz.Close()
	return
}

func main() {
	if len(os.Args) != 2 {
		fmt.Fprintln(os.Stderr, "usage: xbackup ROOT_DIR")
		os.Exit(2)
	}
	files, attrs, err := export(os.Args[1], os.Stdout)
	if err != nil {
		fmt.Fprintln(os.Stderr, "FAILED:", err)
		os.Exit(1)
	}
	fmt.Fprintf(os.Stderr, "DONE: %d entries, %d attributes\n", files, attrs)
}
