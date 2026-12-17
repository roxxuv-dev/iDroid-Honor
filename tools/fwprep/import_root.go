// SPDX-License-Identifier: GPL-3.0-or-later
package main

import (
	"archive/tar"
	"compress/gzip"
	"flag"
	"fmt"
	"io"
	"os"
	"path"
	"path/filepath"
	"strings"
	"syscall"
	"time"
)

// importRoot restores the root/ tree from the prepared backup made by the
// iDroid app. It does not run fwprep: this archive already contains the iOS root.
func importRoot(args []string) error {
	fl := flag.NewFlagSet("import-root", flag.ContinueOnError)
	root := fl.String("root", "", "empty staging directory to restore into")
	if err := fl.Parse(args); err != nil {
		return err
	}
	if *root == "" {
		return fmt.Errorf("import-root needs -root")
	}
	info, err := os.Lstat(*root)
	if err != nil {
		return err
	}
	if !info.IsDir() || info.Mode()&os.ModeSymlink != 0 {
		return fmt.Errorf("staging path is not a real directory")
	}
	entries, err := os.ReadDir(*root)
	if err != nil {
		return err
	}
	if len(entries) != 0 {
		return fmt.Errorf("staging directory is not empty")
	}

	gz, err := gzip.NewReader(os.Stdin)
	if err != nil {
		return fmt.Errorf("not a gzip-compressed tar backup: %w", err)
	}
	defer gz.Close()
	tr := tar.NewReader(gz)
	rootSeen := false
	attrSeen := false
	dirs := make([]restoredDir, 0, 1024)
	for {
		h, nextErr := tr.Next()
		if nextErr == io.EOF {
			break
		}
		if nextErr != nil {
			return fmt.Errorf("read backup archive: %w", nextErr)
		}
		rel, isRoot, nameErr := backupName(h.Name)
		if nameErr != nil {
			return nameErr
		}
		if isRoot {
			if h.Typeflag != tar.TypeDir {
				return fmt.Errorf("archive root entry is not a directory")
			}
			if err := restoreXattrs(*root, h); err != nil {
				return err
			}
			rootSeen = true
			continue
		}
		for key := range h.PAXRecords {
			attrSeen = attrSeen || strings.HasPrefix(key, "SCHILY.xattr.user.")
		}
		if !rootSeen {
			return fmt.Errorf("backup does not begin with its root/ directory")
		}
		if err := ensureBackupParents(*root, rel); err != nil {
			return err
		}
		dst := filepath.Join(*root, filepath.FromSlash(rel))
		switch h.Typeflag {
		case tar.TypeDir:
			if err := makeBackupDir(dst); err != nil {
				return err
			}
			if err := restoreXattrs(dst, h); err != nil {
				return err
			}
			dirs = append(dirs, restoredDir{dst, tarMode(h), h.ModTime})
		case tar.TypeReg, tar.TypeRegA:
			f, err := os.OpenFile(dst, os.O_WRONLY|os.O_CREATE|os.O_EXCL, 0600)
			if err != nil {
				return fmt.Errorf("create %s: %w", rel, err)
			}
			_, copyErr := io.CopyN(f, tr, h.Size)
			closeErr := f.Close()
			if copyErr != nil {
				os.Remove(dst)
				return fmt.Errorf("restore %s: %w", rel, copyErr)
			}
			if closeErr != nil {
				return fmt.Errorf("close %s: %w", rel, closeErr)
			}
			if err := restoreXattrs(dst, h); err != nil {
				return err
			}
			if err := os.Chmod(dst, tarMode(h)); err != nil {
				return fmt.Errorf("set permissions on %s: %w", rel, err)
			}
			if !h.ModTime.IsZero() {
				if err := os.Chtimes(dst, h.ModTime, h.ModTime); err != nil {
					return fmt.Errorf("set time on %s: %w", rel, err)
				}
			}
		case tar.TypeFifo:
			if err := syscall.Mkfifo(dst, uint32(os.FileMode(h.Mode)&07777)); err != nil {
				return fmt.Errorf("restore FIFO %s: %w", rel, err)
			}
			if !h.ModTime.IsZero() {
				if err := os.Chtimes(dst, h.ModTime, h.ModTime); err != nil {
					return fmt.Errorf("set time on FIFO %s: %w", rel, err)
				}
			}
		case tar.TypeSymlink:
			if err := os.Symlink(h.Linkname, dst); err != nil {
				return fmt.Errorf("restore symlink %s: %w", rel, err)
			}
		case tar.TypeLink:
			target, isRoot, err := backupName(h.Linkname)
			if err != nil || isRoot {
				return fmt.Errorf("unsafe hard-link target for %s", rel)
			}
			src := filepath.Join(*root, filepath.FromSlash(target))
			targetInfo, err := os.Lstat(src)
			if err != nil || !targetInfo.Mode().IsRegular() {
				return fmt.Errorf("hard-link target for %s is missing or not a regular file", rel)
			}
			if err := os.Link(src, dst); err != nil {
				return fmt.Errorf("restore hard link %s: %w", rel, err)
			}
		default:
			return fmt.Errorf("unsupported archive entry %q (type %d)", rel, h.Typeflag)
		}
	}
	// Force gzip to its end so its checksum is checked too.
	if _, err := io.Copy(io.Discard, gz); err != nil {
		return fmt.Errorf("finish backup archive: %w", err)
	}
	if !rootSeen {
		return fmt.Errorf("backup has no root/ directory")
	}
	if !attrSeen {
		return fmt.Errorf("backup has no file attributes (made with plain tar); make it again with xbackup")
	}
	for i := len(dirs) - 1; i >= 0; i-- {
		d := dirs[i]
		if err := os.Chmod(d.path, d.mode); err != nil {
			return fmt.Errorf("set directory permissions: %w", err)
		}
		if !d.modTime.IsZero() {
			if err := os.Chtimes(d.path, d.modTime, d.modTime); err != nil {
				return fmt.Errorf("set directory time: %w", err)
			}
		}
	}
	for _, required := range []string{"sbin/launchd", ".system-volume", "private/var/.data-volume"} {
		if _, err := os.Stat(filepath.Join(*root, filepath.FromSlash(required))); err != nil {
			return fmt.Errorf("backup is missing required iOS root entry %s", required)
		}
	}
	return nil
}

// tarMode keeps set-user-ID, set-group-ID and sticky, which os.FileMode(h.Mode) loses.
func tarMode(h *tar.Header) os.FileMode {
	return h.FileInfo().Mode() & (os.ModePerm | os.ModeSetuid | os.ModeSetgid | os.ModeSticky)
}

// restoreXattrs puts back the user.* attributes, where ikernel keeps iOS owners, modes and flags.
func restoreXattrs(dst string, h *tar.Header) error {
	for key, value := range h.PAXRecords {
		name, ok := strings.CutPrefix(key, "SCHILY.xattr.")
		if !ok || !strings.HasPrefix(name, "user.") {
			continue
		}
		if err := syscall.Setxattr(dst, name, []byte(value), 0); err != nil {
			return fmt.Errorf("restore attribute %s of %s: %w", name, h.Name, err)
		}
	}
	return nil
}

type restoredDir struct {
	path    string
	mode    os.FileMode
	modTime time.Time
}

// backupName accepts only entries below the archive's one expected top-level root/ directory.
func backupName(name string) (string, bool, error) {
	if strings.HasPrefix(name, "/") || strings.ContainsRune(name, '\\') {
		return "", false, fmt.Errorf("unsafe path in backup")
	}
	for _, part := range strings.Split(name, "/") {
		if part == ".." {
			return "", false, fmt.Errorf("parent traversal in backup path")
		}
	}
	clean := path.Clean(strings.TrimPrefix(name, "./"))
	if clean == "root" {
		return "", true, nil
	}
	if !strings.HasPrefix(clean, "root/") {
		return "", false, fmt.Errorf("unexpected path outside root/: %s", name)
	}
	rel := strings.TrimPrefix(clean, "root/")
	if rel == "" || rel == "." || strings.HasPrefix(rel, "../") {
		return "", false, fmt.Errorf("invalid path in backup: %s", name)
	}
	return rel, false, nil
}

// Parent components must be real directories, never symlinks. Guest symlinks are
// restored as entries, but cannot be used to write outside the staging tree.
func ensureBackupParents(root, rel string) error {
	parent := filepath.Dir(filepath.FromSlash(rel))
	if parent == "." {
		return nil
	}
	current := root
	for _, part := range strings.Split(parent, string(filepath.Separator)) {
		current = filepath.Join(current, part)
		info, err := os.Lstat(current)
		if os.IsNotExist(err) {
			if err := os.Mkdir(current, 0755); err != nil {
				return err
			}
			continue
		}
		if err != nil {
			return err
		}
		if !info.IsDir() || info.Mode()&os.ModeSymlink != 0 {
			return fmt.Errorf("archive path crosses a non-directory or symlink: %s", current)
		}
	}
	return nil
}

func makeBackupDir(dst string) error {
	info, err := os.Lstat(dst)
	if os.IsNotExist(err) {
		return os.Mkdir(dst, 0700)
	}
	if err != nil {
		return err
	}
	if !info.IsDir() || info.Mode()&os.ModeSymlink != 0 {
		return fmt.Errorf("archive directory conflicts with another entry: %s", dst)
	}
	return nil
}
